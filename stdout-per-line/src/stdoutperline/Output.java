package stdoutperline;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

// Takes the place of System.out. Each print call sends one stdout_written event, with all the
// text the call printed, and then passes the text on to the program's real output.
// A print call often makes other print calls (println prints the text, then the new line),
// so the text is collected until the outermost call returns.
final class Output extends PrintStream {
    private final ByteArrayOutputStream text;
    private final PrintStream out;
    private final OutputStream calls;
    private final Lines lines;
    private final Charset charset;
    private int depth;

    Output(PrintStream out, OutputStream calls, String file) {
        this(new ByteArrayOutputStream(), out, calls, file);
    }

    private Output(ByteArrayOutputStream text, PrintStream out, OutputStream calls, String file) {
        super(text, false, out.charset());
        this.text = text;
        this.out = out;
        this.calls = calls;
        this.lines = new Lines(file);
        this.charset = out.charset();
    }

    private synchronized void whole(Runnable print) {
        depth++;
        try {
            print.run();
        } finally {
            depth--;
        }
        if (depth == 0) send();
    }

    private void send() {
        super.flush();
        if (text.size() == 0) return;
        var bytes = text.toByteArray();
        text.reset();
        out.write(bytes, 0, bytes.length);
        out.flush();
        int line = lines.current();
        var event = "@stdout_written\t" + (line > 0 ? line : "") + "\t" + escape(new String(bytes, charset)) + "\n";
        try {
            calls.write(event.getBytes(StandardCharsets.UTF_8));
            calls.flush();
        } catch (IOException e) {
            // The caller has stopped reading, so the event has nowhere to go.
        }
    }

    static String escape(String field) {
        var escaped = new StringBuilder(field.length());
        for (int i = 0; i < field.length(); i++) {
            char c = field.charAt(i);
            switch (c) {
                case '\\' -> escaped.append("\\\\");
                case '\t' -> escaped.append("\\t");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                default -> escaped.append(c);
            }
        }
        return escaped.toString();
    }

    @Override public void flush() { whole(() -> {}); }
    @Override public void write(int b) { whole(() -> super.write(b)); }
    @Override public void write(byte[] buf, int off, int len) { whole(() -> super.write(buf, off, len)); }
    @Override public void write(byte[] buf) throws IOException { whole(() -> super.write(buf, 0, buf.length)); }
    @Override public void writeBytes(byte[] buf) { whole(() -> super.write(buf, 0, buf.length)); }
    @Override public void print(boolean b) { whole(() -> super.print(b)); }
    @Override public void print(char c) { whole(() -> super.print(c)); }
    @Override public void print(int i) { whole(() -> super.print(i)); }
    @Override public void print(long l) { whole(() -> super.print(l)); }
    @Override public void print(float f) { whole(() -> super.print(f)); }
    @Override public void print(double d) { whole(() -> super.print(d)); }
    @Override public void print(char[] s) { whole(() -> super.print(s)); }
    @Override public void print(String s) { whole(() -> super.print(s)); }
    @Override public void print(Object obj) { whole(() -> super.print(obj)); }
    @Override public void println() { whole(super::println); }
    @Override public void println(boolean x) { whole(() -> super.println(x)); }
    @Override public void println(char x) { whole(() -> super.println(x)); }
    @Override public void println(int x) { whole(() -> super.println(x)); }
    @Override public void println(long x) { whole(() -> super.println(x)); }
    @Override public void println(float x) { whole(() -> super.println(x)); }
    @Override public void println(double x) { whole(() -> super.println(x)); }
    @Override public void println(char[] x) { whole(() -> super.println(x)); }
    @Override public void println(String x) { whole(() -> super.println(x)); }
    @Override public void println(Object x) { whole(() -> super.println(x)); }

    @Override
    public PrintStream printf(String format, Object... args) {
        whole(() -> super.format(format, args));
        return this;
    }

    @Override
    public PrintStream printf(Locale l, String format, Object... args) {
        whole(() -> super.format(l, format, args));
        return this;
    }

    @Override
    public PrintStream format(String format, Object... args) {
        whole(() -> super.format(format, args));
        return this;
    }

    @Override
    public PrintStream format(Locale l, String format, Object... args) {
        whole(() -> super.format(l, format, args));
        return this;
    }

    @Override
    public PrintStream append(CharSequence csq) {
        whole(() -> super.append(csq));
        return this;
    }

    @Override
    public PrintStream append(CharSequence csq, int start, int end) {
        whole(() -> super.append(csq, start, end));
        return this;
    }

    @Override
    public PrintStream append(char c) {
        whole(() -> super.append(c));
        return this;
    }
}
