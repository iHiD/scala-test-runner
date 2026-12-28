# Line trace for programs on the JVM

This folder builds `line-trace.jar`, which makes a compiled program report each line of one source file as it runs, and each change to a local variable.
The same folder is in the Java, Kotlin, Scala and Groovy test runners on https://github.com/iHiD, so a change to it belongs in all four.

## How it works

The JVM has no hook that calls a program on every line.
A class file keeps the line number where each statement starts, and the name and scope of each local variable.
The rewriter uses those, so it works the same whatever language compiled the class.

1. The rewriter (`linetrace.Rewriter`) reads each class compiled from the named source file, with the ASM library.
2. In every method it inserts a call at each place where a line starts, and before each return.
   Each call first passes the local variables that hold a value at that point, then the line.
3. The runtime (`linetrace.Trace`) receives those calls while the program runs.
   It keeps the text of each variable for each method call, and sends a change as soon as it sees one, against the line that was running until then.
   It writes each event straight to the pipe named in `INTEROP_CALLS`, so the events and the program's calls arrive in the order they happened.
4. After 10,000 lines it sends `@lines_stopped` and stops.
   From then on, one check at each inserted place skips the rest.

The rewriter runs in one of two ways:

- `java -cp line-trace.jar linetrace.Rewriter <source file> <classes folder> [<classpath>]` rewrites the classes in a folder, once, after the compiler.
- `java -javaagent:line-trace.jar=<source file> ...` rewrites them as the program loads them, for a runner that compiles and runs in one step.

The rewriter checks which locals hold a value at each place with ASM's analyzer, so it never reads a variable before it is assigned.
It works out the stack map frames again, and reads class files to find a common superclass, so it loads none of the program's classes.
If it can't rewrite a class, that class runs untraced.

Kotlin gives the lines of an inlined function, such as `repeat`, numbers past the end of the file.
The rewriter reads the class's SMAP to turn them back into the student's lines, and leaves out the lines of the inlined function itself.

Scala gives the code that sets up an `object` the line of the first definition in the file, so that line would show whenever the object is first used.
The rewriter leaves out every static initialiser, Scala's `writeReplace` and `$deserializeLambda$`, and a constructor's line if all it does is call the superclass's constructor.
Scala passes a `var` that a lambda changes, such as one changed in a `for` loop, to the lambda as `moved$1` in a `scala.runtime.IntRef` or similar.
The rewriter reports it under its own name, and leaves it out of the lambda's first line, where it hasn't changed.
These Scala changes are only in the Scala runner's copy of this folder so far.

## Building it

`sh line-trace/build.sh <jar>` downloads ASM 9.11.1 from Maven Central, checks each jar's SHA-256, compiles the classes for Java 21 and writes one jar with ASM inside.
Each test runner's Dockerfile runs it in a stage that has a JDK.
