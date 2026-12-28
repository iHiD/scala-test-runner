package stdoutperline;

import java.io.FileOutputStream;
import java.io.IOException;

// bin/run-program.sh starts the program with this agent, and names the student's file as the
// agent's argument, such as -javaagent:stdout-per-line.jar=Main.scala.
public final class Agent {
    private Agent() {
    }

    public static void premain(String file) {
        var calls = System.getenv("INTEROP_CALLS");
        if (calls == null || calls.isEmpty()) return;
        try {
            System.setOut(new Output(System.out, new FileOutputStream(calls, true), file));
        } catch (IOException e) {
            // With no pipe to write to, the program's output is left as it is.
        }
    }
}
