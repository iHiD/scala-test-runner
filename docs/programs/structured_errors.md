# Errors (`programs.structured_errors`)

When a program doesn't compile, or stops with an exception that nothing caught, `bin/run-program.sh` sends an `error_raised` event for each error.
After a runtime error, it also sends an `error_frame_added` event for each place in `Main.scala` that was running, innermost first.
The usual messages still go to the error output.

## Compile errors

`bin/run-program.sh` compiles the program with `ProgramCompile` (in `src/main/scala/ProgramCompile.scala`), which runs the compiler as `scalac` does.
For each error the compiler reports, it also writes an event, which the script sends to the caller:

```
@error_raised	compile	3	E007	Found:    ("far" : String)\nRequired: Int	file	Main.scala	start_column	20	end_line	3	end_column	24	raw	-- [E007] Type Mismatch Error: ./Main.scala:3:19 ---...
```

- The kind is `syntax` for a syntax error and `compile` for any other error.
- The type is the compiler's error code, such as `E007`.
  Some errors have no code, and their type is empty.
- The line and `start_column` are where the error's highlighted code starts, counted from 1.
  `end_line` and `end_column` are its last character.
  They are left out when the error marks one place.
- `raw` is the compiler's whole message, as it appears on the error output.
- An error from the compiler's own settings has no line or `file`.

## Runtime errors

The program's error output goes through a file.
If the program exits with an error, `bin/program_errors.awk` reads the stack trace from it:

```
@error_raised	runtime	3	java.lang.ArrayIndexOutOfBoundsException	Index 3 out of bounds for length 2	file	Main.scala	raw	Exception in thread "main" ...
@error_frame_added	3	Main.scala	Counter.first
@error_frame_added	6	Main.scala	count
@error_frame_added	10	Main.scala	main
```

The awk gives each frame its name in the Scala source:

- A top-level `def first` is `Main$package$.first` on the JVM, and `first` in the event.
- A `def` in `object Counter` is `Counter$.first`, and `Counter.first` in the event.
- A lambda inside `count` is `Main$package$.count$$anonfun$1`, and `count` in the event.
  If the lambda and the `def` around it are on the same line, only one frame is sent.
- `@main def main` adds a class `main` that calls it, at the line of the `def`.
  Its frame is left out.

The error's line is the innermost frame's line.
If no frame is in `Main.scala`, the line is empty and the event has no `file`.
