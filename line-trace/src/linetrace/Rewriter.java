package linetrace;

import java.io.IOException;
import java.io.InputStream;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicInterpreter;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.Frame;

// Rewrites the classes compiled from one source file so that they report each line and each change
// to a local variable to linetrace.Trace. It reads only what the compiler leaves in a class file
// (line numbers and local variable names), so it works the same for Java, Kotlin, Scala and Groovy.
//
// As a program:  java -cp line-trace.jar linetrace.Rewriter <source file name> <classes folder> [<classpath>]
//   rewrites the matching classes in the folder in place.
// As an agent:   java -javaagent:line-trace.jar=<source file name> ...
//   rewrites them as they load.
public final class Rewriter {
    static final String TRACE = "linetrace/Trace";
    static final String FRAME = "Llinetrace/Trace$Frame;";

    private Rewriter() {
    }

    public static void main(String[] args) throws IOException {
        var file = args[0];
        var classes = Path.of(args[1]);
        var urls = new ArrayList<URL>();
        urls.add(classes.toUri().toURL());
        if (args.length > 2) {
            for (var entry : args[2].split(":")) {
                if (!entry.isEmpty()) urls.add(Path.of(entry).toUri().toURL());
            }
        }
        var loader = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
        try (var paths = Files.walk(classes)) {
            for (var path : paths.filter(p -> p.toString().endsWith(".class")).toList()) {
                byte[] rewritten;
                try {
                    rewritten = rewrite(Files.readAllBytes(path), file, loader);
                } catch (RuntimeException e) {
                    // A class the rewriter can't handle runs untraced, so the program still runs.
                    rewritten = null;
                }
                if (rewritten != null) Files.write(path, rewritten);
            }
        }
    }

    public static void premain(String file, Instrumentation instrumentation) {
        instrumentation.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain domain, byte[] bytes) {
                if (loader == null || name == null || name.startsWith("linetrace/") || name.startsWith("java/") || name.startsWith("jdk/")
                        || name.startsWith("sun/") || name.startsWith("kotlin/") || name.startsWith("scala/") || name.startsWith("groovy")
                        || name.startsWith("org/")) {
                    return null;
                }
                try {
                    return rewrite(bytes, file, loader);
                } catch (Throwable e) {
                    return null;
                }
            }
        });
    }

    // Returns null for a class that comes from another file.
    static byte[] rewrite(byte[] bytes, String file, ClassLoader loader) {
        var reader = new ClassReader(bytes);
        if (!file.equals(sourceFile(reader))) return null;
        var node = new ClassNode();
        reader.accept(node, 0);
        var lines = new SourceLines(node.sourceDebug);
        for (var method : node.methods) {
            if ((method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE | Opcodes.ACC_BRIDGE)) != 0) continue;
            if (UNTRACED.contains(method.name)) continue;
            try {
                instrument(node.name, method, lines);
            } catch (AnalyzerException e) {
                // A method the analyzer can't follow runs untraced.
            }
        }
        var writer = new Writer(loader);
        node.accept(writer);
        return writer.toByteArray();
    }

    static String sourceFile(ClassReader reader) {
        var source = new String[1];
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visitSource(String name, String debug) {
                source[0] = name;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_FRAMES);
        return source[0];
    }

    // A static initialiser runs when a class is first used, which can be in the middle of another line.
    // Scala gives these, and the code that makes a Scala object, the line of the first definition in the file.
    static final Set<String> UNTRACED = Set.of("<clinit>", "writeReplace", "$deserializeLambda$");

    static void instrument(String owner, MethodNode method, SourceLines lines) throws AnalyzerException {
        var code = method.instructions;
        var points = new ArrayList<AbstractInsnNode>();
        for (var insn : code) {
            if (insn instanceof LineNumberNode line && method.name.equals("<init>") && onlyCallsSuper(line)) continue;
            if (insn instanceof LineNumberNode || isReturn(insn)) points.add(insn);
        }
        if (points.stream().noneMatch(p -> p instanceof LineNumberNode)) return;

        Frame<BasicValue>[] frames = new Analyzer<>(new BasicInterpreter()).analyze(owner, method);
        int frame = method.maxLocals;
        var variables = method.localVariables == null ? List.<LocalVariableNode>of() : method.localVariables;
        boolean isMain = method.name.equals("main");

        // Inserting code moves the instructions, so every position is taken first.
        var positions = new java.util.HashMap<AbstractInsnNode, Integer>();
        for (var point : points) positions.put(point, code.indexOf(point));
        var scopes = new java.util.HashMap<LocalVariableNode, int[]>();
        for (var variable : variables) scopes.put(variable, new int[] {code.indexOf(variable.start), code.indexOf(variable.end)});

        int previous = -1;
        for (var point : points) {
            int at = positions.get(point);
            int since = previous;
            previous = at;
            if (frames[at] == null) continue;
            var inserted = new InsnList();
            // Each variable is read at the start of each line and before the method returns, so a
            // change shows against the line that made it.
            for (var variable : variables) {
                var scope = scopes.get(variable);
                if (scope[0] > at) continue;
                // A variable that went out of scope since the last place, such as one set on the last
                // line of a block, is still read, unless another variable has taken its slot.
                if (scope[1] <= at && (scope[1] <= since || reused(variable, scope[1], at, scopes))) continue;
                if (!reported(variable, isMain)) continue;
                var type = Type.getType(variable.desc);
                var value = frames[at].getLocal(variable.index);
                if (!matches(value, type)) continue;
                inserted.add(new VarInsnNode(Opcodes.ALOAD, frame));
                inserted.add(new LdcInsnNode(shownName(variable)));
                inserted.add(new VarInsnNode(type.getOpcode(Opcodes.ILOAD), variable.index));
                var receiver = isCaptured(variable) ? "captured" : "var";
                inserted.add(new MethodInsnNode(Opcodes.INVOKESTATIC, TRACE, receiver, "(" + FRAME + "Ljava/lang/String;" + argument(type) + ")V"));
            }
            if (point instanceof LineNumberNode lineNode) {
                int line = lines.map(lineNode.line);
                if (line > 0) {
                    inserted.add(new VarInsnNode(Opcodes.ALOAD, frame));
                    inserted.add(new LdcInsnNode(line));
                    inserted.add(new MethodInsnNode(Opcodes.INVOKESTATIC, TRACE, "line", "(" + FRAME + "I)V"));
                }
            }
            if (inserted.size() == 0) continue;
            // Once tracing has stopped, one check per place skips the inserted calls.
            var skip = new LabelNode();
            inserted.insert(new JumpInsnNode(Opcodes.IFNE, skip));
            inserted.insert(new FieldInsnNode(Opcodes.GETSTATIC, TRACE, "off", "Z"));
            inserted.add(skip);
            if (point instanceof LineNumberNode) {
                code.insert(point, inserted);
            } else {
                code.insertBefore(point, inserted);
            }
        }

        var start = new InsnList();
        start.add(new MethodInsnNode(Opcodes.INVOKESTATIC, TRACE, "enter", "()" + FRAME));
        start.add(new VarInsnNode(Opcodes.ASTORE, frame));
        code.insert(start);
        method.maxLocals = frame + 1;
    }

    static boolean reused(LocalVariableNode variable, int from, int to, java.util.Map<LocalVariableNode, int[]> scopes) {
        for (var other : scopes.entrySet()) {
            var start = other.getValue()[0];
            if (other.getKey() != variable && other.getKey().index == variable.index && start >= from && start <= to) return true;
        }
        return false;
    }

    // A constructor's first line often only calls the superclass's constructor, such as the line of
    // a Scala object, which would show the object's line whenever the object is first used.
    static boolean onlyCallsSuper(LineNumberNode line) {
        int step = 0;
        for (var insn = line.getNext(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LineNumberNode) return step == 2;
            if (insn.getOpcode() < 0) continue;
            if (step == 0 && insn.getOpcode() == Opcodes.ALOAD && ((VarInsnNode) insn).var == 0) step = 1;
            else if (step == 1 && insn instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKESPECIAL && call.name.equals("<init>")) step = 2;
            else return step == 2 && isReturn(insn);
        }
        return false;
    }

    // Scala passes a local variable that a lambda changes, such as `moved` in a `for` loop, to the
    // lambda as `moved$1`, held in a scala.runtime.IntRef or similar.
    static boolean isCaptured(LocalVariableNode variable) {
        return variable.name.matches("[A-Za-z]\\w*\\$\\d+") && variable.desc.startsWith("Lscala/runtime/") && variable.desc.endsWith("Ref;");
    }

    static String shownName(LocalVariableNode variable) {
        return isCaptured(variable) ? variable.name.substring(0, variable.name.indexOf('$')) : variable.name;
    }

    static boolean isReturn(AbstractInsnNode insn) {
        int op = insn.getOpcode();
        return op >= Opcodes.IRETURN && op <= Opcodes.RETURN;
    }

    // Names with a $ in them belong to the compiler, such as Kotlin's $i$a$-repeat and Scala's x$1.
    static boolean reported(LocalVariableNode variable, boolean isMain) {
        var name = variable.name;
        if (isCaptured(variable)) return true;
        if (name.equals("this") || name.contains("$") || name.startsWith("_") || name.startsWith("<")) return false;
        return !(isMain && name.equals("args") && variable.desc.equals("[Ljava/lang/String;"));
    }

    static boolean matches(BasicValue value, Type type) {
        if (value == null || value == BasicValue.UNINITIALIZED_VALUE) return false;
        return switch (type.getSort()) {
            case Type.BOOLEAN, Type.CHAR, Type.BYTE, Type.SHORT, Type.INT -> value == BasicValue.INT_VALUE;
            case Type.LONG -> value == BasicValue.LONG_VALUE;
            case Type.FLOAT -> value == BasicValue.FLOAT_VALUE;
            case Type.DOUBLE -> value == BasicValue.DOUBLE_VALUE;
            default -> value == BasicValue.REFERENCE_VALUE;
        };
    }

    static String argument(Type type) {
        return switch (type.getSort()) {
            case Type.BOOLEAN -> "Z";
            case Type.CHAR -> "C";
            case Type.BYTE, Type.SHORT, Type.INT -> "I";
            case Type.LONG -> "J";
            case Type.FLOAT -> "F";
            case Type.DOUBLE -> "D";
            default -> "Ljava/lang/Object;";
        };
    }

    // The writer works out the stack map frames again. Where two branches hold different classes,
    // it finds their common superclass by reading class files, so it loads none of the student's classes.
    static final class Writer extends ClassWriter {
        final ClassLoader loader;

        Writer(ClassLoader loader) {
            super(ClassWriter.COMPUTE_FRAMES);
            this.loader = loader;
        }

        @Override
        protected String getCommonSuperClass(String a, String b) {
            var chain = new HashSet<String>();
            for (var c = a; c != null; c = superName(c)) chain.add(c);
            for (var c = b; c != null; c = superName(c)) {
                if (chain.contains(c)) return c;
            }
            return "java/lang/Object";
        }

        String superName(String name) {
            if (name.equals("java/lang/Object")) return null;
            try (InputStream in = open(name)) {
                if (in == null) return null;
                var reader = new ClassReader(in);
                return (reader.getAccess() & Opcodes.ACC_INTERFACE) != 0 ? "java/lang/Object" : reader.getSuperName();
            } catch (IOException e) {
                return null;
            }
        }

        InputStream open(String name) {
            var in = loader.getResourceAsStream(name + ".class");
            return in != null ? in : ClassLoader.getSystemResourceAsStream(name + ".class");
        }
    }

    // Kotlin gives the lines of an inlined function, such as repeat, numbers past the end of the
    // file, and says in the class's SMAP which file and line each one comes from.
    static final class SourceLines {
        final List<int[]> ranges = new ArrayList<>();
        final boolean mapped;

        SourceLines(String smap) {
            mapped = smap != null && smap.startsWith("SMAP");
            if (!mapped) return;
            var lines = smap.split("\n");
            int i = 0;
            while (i < lines.length && !lines[i].startsWith("*S")) i++;
            // The first file listed in the first stratum is the class's own source file.
            String own = null;
            boolean inFiles = false, inLines = false;
            int file = 0;
            for (i++; i < lines.length; i++) {
                var text = lines[i].trim();
                if (text.startsWith("*S") || text.equals("*E")) break;
                if (text.equals("*F")) {
                    inFiles = true;
                    continue;
                }
                if (text.equals("*L")) {
                    inFiles = false;
                    inLines = true;
                    continue;
                }
                if (inFiles && own == null) {
                    var parts = text.replace("+ ", "").split(" ");
                    own = parts[0];
                } else if (inLines) {
                    // InputStart[#File][,Repeat]:OutputStart[,Increment]
                    var sides = text.split(":");
                    var input = sides[0].split(",");
                    var startAndFile = input[0].split("#");
                    if (startAndFile.length > 1) file = Integer.parseInt(startAndFile[1]);
                    int inStart = Integer.parseInt(startAndFile[0]);
                    int repeat = input.length > 1 ? Integer.parseInt(input[1]) : 1;
                    var output = sides[1].split(",");
                    int outStart = Integer.parseInt(output[0]);
                    int increment = output.length > 1 ? Integer.parseInt(output[1]) : 1;
                    if (String.valueOf(file).equals(own)) ranges.add(new int[] {outStart, outStart + repeat * increment, inStart, increment});
                }
            }
        }

        // Returns 0 for a line from another file.
        int map(int line) {
            if (!mapped) return line;
            for (var range : ranges) {
                if (line >= range[0] && line < range[1]) return range[2] + (line - range[0]) / Math.max(range[3], 1);
            }
            return 0;
        }
    }
}
