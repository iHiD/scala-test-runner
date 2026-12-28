# Program runs: `executed_lines`

When `bin/run-program.sh` runs a program, the caller is told each line of `Main.scala` as it runs.
A caller can use the lines to play the run back one line at a time.

## The events

An event is one line on the calls pipe, made of fields separated by tabs.
The first field is `@` and the event's name.
An event gets no reply.
Calls and events share one pipe, so the caller reads them in the order they happened.

| Event | Fields | When |
|---|---|---|
| `@line_started` | The line | Before each line of `Main.scala` runs |
| `@variable_changed` | The line that made the change, the variable's name, its value | Once for each local variable or parameter that a line changed |
| `@lines_stopped` | The line | After 10,000 `@line_started` events |

- Inside a field, a tab is written `\t`, a new line `\n`, a carriage return `\r` and a backslash `\\`.
- The changes a line made are sent before the next `@line_started` of the same method call, or before the method returns.
  So a change made by a method's last line arrives before the method returns.
- If a line calls a method and then sets a variable from the result, the change arrives after the called method's lines, and it names the calling line.
- A method's parameters are sent as changes on the method's first line, straight after its `@line_started`.
- The body of a `for` loop runs as a lambda.
  Its variable, such as `i`, is sent on the body's first line each time the loop goes round.
  A `var` that the body changes is sent on the line that changed it, and again on the `for` line once the loop ends.
- The line of `@main def main()` is sent once, before the program's first line.
- No event carries a depth.
- Each value is text, cut at 100 characters.
  A string shows as `"maze"`, a `Char` as `'a'`, a list as `List(1, 2)`, and a lambda as `<lambda>`.
  An object of the student's own class with no `toString` shows its fields, as `Robot { position = 3 }`.
- After `@lines_stopped` the program carries on with no more line or variable events, and its calls still reach the caller.

For example, `program-tests/lines/Main.scala` sends the lines in `program-tests/lines/expected_calls.txt`.
In this part of it, line 13 is `var total = walk(2)`, and lines 1 to 6 are `walk`:

```
@line_started	13
@line_started	2
@variable_changed	2	count	2
@variable_changed	2	moved	0
@line_started	3
@line_started	4
@variable_changed	4	i	0
program_started	0
move	4
@line_started	5
@variable_changed	5	moved	1
...
@variable_changed	3	moved	2
@line_started	6
@variable_changed	13	total	2
```

## How it works

`bin/run-program.sh` compiles the program, then starts it with `line-trace.jar` as a Java agent.
The agent rewrites the classes from `Main.scala` as they load, and inserts the calls that report each line.
[line-trace/README.md](../../line-trace/README.md) says how the rewriter works.
The Dockerfile builds the jar from `line-trace/` in a stage of its own.

## What it leaves out

- Only `Main.scala` is traced.
  Other files run untraced.
- A field is not a local variable, so a method that changes a field of an object shows no change on that line.
  The change shows on the caller's line if the caller holds the object in a variable.
  The `val`s and `var`s of an `object` never show.
- The code that sets up a Scala `object` or a class's static fields isn't traced, because it can run in the middle of another line.
- Several statements on one line make one `@line_started`.
- A variable with a name that starts with `_` is left out, and so are the compiler's own variables, such as `x$1`.
- Events from two threads would mix.
  This has not been tried.

## What it costs

A short program runs about 0.05 seconds slower, measured in the image on a Mac.
The agent rewrites the classes as they load, which saves starting a second JVM after the compiler.
