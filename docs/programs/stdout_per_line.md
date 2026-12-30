# Output (`programs.stdout_per_line`)

For each print to standard output, the program sends a `stdout_written` event.
Its fields are the line of `Main.scala` that printed it and the text.
The line is empty when the print didn't come from `Main.scala`.
The caller then knows which calls each piece of output came between.
The text still goes to the program's output.

```
move	2
@stdout_written	3	moved\n
```

`bin/run-program.sh` starts the JVM with `stdout-per-line.jar` as an agent, built in the image from the runner's `stdout-per-line/` folder.
The folder is a copy of the Java test runner's.
Before the program starts, the agent replaces `System.out` with a stream that sends each print as one event.
It takes the line from the innermost frame of `Main.scala` on the stack.

- `println`, `print` and `printf` send one event each, with all the text the call printed.
  So do `Console.out` and `System.out`, because `scala.Console` first reads `System.out` after the agent has replaced it.
- A print inside a function or a lambda sends the line of the print, not the line of the call.
- A tab, a new line, a carriage return and a backslash in the text are escaped, so one print is always one line on the pipe.
- Output written to `System.err` or `Console.err` sends no event.
- If `println(x)` calls a `toString` that prints too, both texts go in one event, at the line of `println(x)`.
