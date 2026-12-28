package linetrace;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// The rewriter inserts calls to these methods into the student's compiled code.
// Each line is sent to the caller as it starts, and each change to a variable as soon as it is seen,
// on the pipe that carries the program's calls. So the caller reads lines, changes and calls in the
// order they happened.
public final class Trace {
    public static final class Frame {
        int line;
        final Map<String, String> seen = new HashMap<>();
        // What the method's parameters hold, until its first line has started.
        List<String[]> waiting = new ArrayList<>();
    }

    static final int LINE_LIMIT = 10_000;
    static final Frame UNUSED = new Frame();
    static final OutputStream OUT = open();

    // True when nobody is listening, once the line limit is reached, and while a value is being
    // turned into text (its toString may be the student's own code, which is traced too).
    public static boolean off = OUT == null;
    static boolean formatting;
    static Frame last;
    static int lines;

    private Trace() {
    }

    public static Frame enter() {
        return off || formatting ? UNUSED : new Frame();
    }

    public static synchronized void line(Frame frame, int line) {
        if (off || formatting || frame == UNUSED) return;
        // Several places on one line, such as the parts of a `for`, make one event.
        if (last == frame && frame.line == line) return;
        if (++lines > LINE_LIMIT) {
            off = true;
            last = null;
            write("@lines_stopped\t" + line);
            return;
        }
        frame.line = line;
        last = frame;
        write("@line_started\t" + line);
        // The parameters are reported on the method's first line.
        if (frame.waiting == null) return;
        for (var change : frame.waiting) changed(line, change[0], change[1]);
        frame.waiting = null;
    }

    public static void var(Frame frame, String name, int value) {
        if (!off && !formatting && frame != UNUSED) seen(frame, name, Integer.toString(value));
    }

    public static void var(Frame frame, String name, long value) {
        if (!off && !formatting && frame != UNUSED) seen(frame, name, Long.toString(value));
    }

    public static void var(Frame frame, String name, float value) {
        if (!off && !formatting && frame != UNUSED) seen(frame, name, Float.toString(value));
    }

    public static void var(Frame frame, String name, double value) {
        if (!off && !formatting && frame != UNUSED) seen(frame, name, Double.toString(value));
    }

    public static void var(Frame frame, String name, boolean value) {
        if (!off && !formatting && frame != UNUSED) seen(frame, name, Boolean.toString(value));
    }

    public static void var(Frame frame, String name, char value) {
        if (!off && !formatting && frame != UNUSED) seen(frame, name, Format.character(value));
    }

    public static void var(Frame frame, String name, Object value) {
        if (off || formatting || frame == UNUSED) return;
        String text;
        formatting = true;
        try {
            text = Format.value(value);
        } finally {
            formatting = false;
        }
        seen(frame, name, text);
    }

    // A variable that a lambda shares with the method around it already showed there, so its value
    // on the lambda's first line isn't a change.
    public static void captured(Frame frame, String name, Object value) {
        if (off || formatting || frame == UNUSED) return;
        if (frame.waiting == null) {
            var(frame, name, value);
            return;
        }
        formatting = true;
        try {
            frame.seen.put(name, Format.value(value));
        } finally {
            formatting = false;
        }
    }

    // A change is seen at the next place a line begins, or just before the method returns,
    // and it belongs to the line that was running until then.
    private static synchronized void seen(Frame frame, String name, String text) {
        if (text.equals(frame.seen.put(name, text))) return;
        if (frame.waiting != null) frame.waiting.add(new String[] {name, text});
        else changed(frame.line, name, text);
    }

    private static void changed(int line, String name, String text) {
        write("@variable_changed\t" + line + "\t" + escape(name) + "\t" + escape(text));
    }

    // A tab or a new line inside a field would end the field or the event.
    static String escape(String field) {
        return field.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r");
    }

    private static void write(String event) {
        try {
            OUT.write((event + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            off = true;
        }
    }

    private static OutputStream open() {
        var path = System.getenv("INTEROP_CALLS");
        try {
            return path == null ? null : new FileOutputStream(path, true);
        } catch (IOException e) {
            return null;
        }
    }
}
