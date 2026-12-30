package stdoutperline;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// Finds the line of the student's file that is running, from the innermost frame in that file.
// Kotlin numbers the lines of an inlined function, such as println, past the end of the file.
// The class's SMAP says which line of the student's file called the inlined function.
final class Lines {
    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    private final String file;
    private final Map<Class<?>, Smap> smaps = new HashMap<>();

    Lines(String file) {
        this.file = file;
    }

    // Returns 0 when no frame is in the student's file.
    int current() {
        return WALKER.walk(frames -> frames
            .filter(frame -> file.equals(frame.getFileName()))
            .mapToInt(frame -> smaps.computeIfAbsent(frame.getDeclaringClass(), Smap::of).map(frame.getLineNumber()))
            .filter(line -> line > 0)
            .findFirst()
            .orElse(0));
    }

    static final class Smap {
        static final Smap NONE = new Smap(null);

        // Each range is {first output line, last output line, first input line, increment}.
        final List<int[]> own = new ArrayList<>();
        final List<int[]> callers = new ArrayList<>();
        final boolean mapped;

        Smap(String smap) {
            mapped = smap != null && smap.startsWith("SMAP");
            if (!mapped) return;
            String stratum = null;
            String ownFile = null;
            boolean inFiles = false;
            boolean inLines = false;
            String fileId = "1";
            for (var raw : smap.split("\n")) {
                var text = raw.trim();
                if (text.startsWith("*S ")) {
                    stratum = text.substring(3);
                    inFiles = inLines = false;
                    fileId = "1";
                } else if (text.equals("*F")) {
                    inFiles = true;
                } else if (text.equals("*L")) {
                    inFiles = false;
                    inLines = true;
                } else if (text.startsWith("*")) {
                    inFiles = inLines = false;
                } else if (inFiles && ownFile == null && "Kotlin".equals(stratum) && text.startsWith("+ ")) {
                    ownFile = text.substring(2).split(" ")[0];
                } else if (inLines) {
                    // InputStart[#FileId][,RepeatCount]:OutputStart[,OutputIncrement]
                    var sides = text.split(":");
                    var input = sides[0].split(",");
                    var startAndFile = input[0].split("#");
                    if (startAndFile.length > 1) fileId = startAndFile[1];
                    int inStart = Integer.parseInt(startAndFile[0]);
                    int repeat = input.length > 1 ? Integer.parseInt(input[1]) : 1;
                    var output = sides[1].split(",");
                    int outStart = Integer.parseInt(output[0]);
                    int increment = output.length > 1 ? Integer.parseInt(output[1]) : 1;
                    var range = new int[] {outStart, outStart + repeat * increment - 1, inStart, increment};
                    if ("KotlinDebug".equals(stratum)) callers.add(range);
                    else if ("Kotlin".equals(stratum) && fileId.equals(ownFile)) own.add(range);
                }
            }
        }

        // Returns 0 for a line of an inlined function that the SMAP doesn't trace back to the student's file.
        int map(int line) {
            if (!mapped) return line;
            for (var ranges : List.of(callers, own)) {
                for (var range : ranges) {
                    if (line >= range[0] && line <= range[1]) return range[2] + (line - range[0]) / range[3];
                }
            }
            return 0;
        }

        static Smap of(Class<?> type) {
            var loader = type.getClassLoader();
            if (loader == null) return NONE;
            try (var stream = loader.getResourceAsStream(type.getName().replace('.', '/') + ".class")) {
                return stream == null ? NONE : new Smap(sourceDebugExtension(stream.readAllBytes()));
            } catch (IOException | RuntimeException e) {
                return NONE;
            }
        }

        // Reads the SourceDebugExtension attribute of a class file, which holds Kotlin's SMAP.
        static String sourceDebugExtension(byte[] bytes) throws IOException {
            var in = new DataInputStream(new ByteArrayInputStream(bytes));
            in.skipBytes(8);
            int count = in.readUnsignedShort();
            var utf8 = new String[count];
            for (int i = 1; i < count; i++) {
                int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> utf8[i] = in.readUTF();
                    case 3, 4, 9, 10, 11, 12, 17, 18 -> in.skipBytes(4);
                    case 5, 6 -> {
                        in.skipBytes(8);
                        i++;
                    }
                    case 7, 8, 16, 19, 20 -> in.skipBytes(2);
                    case 15 -> in.skipBytes(3);
                    default -> {
                        return null;
                    }
                }
            }
            in.skipBytes(6);
            in.skipBytes(2 * in.readUnsignedShort());
            for (int members = 0; members < 2; members++) {
                int memberCount = in.readUnsignedShort();
                for (int m = 0; m < memberCount; m++) {
                    in.skipBytes(6);
                    int attributes = in.readUnsignedShort();
                    for (int a = 0; a < attributes; a++) {
                        in.skipBytes(2);
                        in.skipBytes(in.readInt());
                    }
                }
            }
            int attributes = in.readUnsignedShort();
            for (int a = 0; a < attributes; a++) {
                var name = utf8[in.readUnsignedShort()];
                int length = in.readInt();
                if ("SourceDebugExtension".equals(name)) {
                    var data = new byte[length];
                    in.readFully(data);
                    return new String(data, StandardCharsets.UTF_8);
                }
                in.skipBytes(length);
            }
            return null;
        }
    }
}
