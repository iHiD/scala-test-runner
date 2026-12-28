#!/usr/bin/env bash

# Synopsis:
# Compile and run the program in a folder once.

# Arguments:
# $1: path to the folder that holds the program, with Main.scala as its entry file

# Environment:
# INTEROP_CALLS and INTEROP_REPLIES are the paths of two named pipes, set by the caller.
# The program inherits them, and its library uses them to talk to the caller.

# Output:
# The program's output, error output and exit code.
# If the program doesn't compile, the error output and exit code are the compiler's.

# Example:
# INTEROP_CALLS=/tmp/calls INTEROP_REPLIES=/tmp/replies ./bin/run-program.sh path/to/program/folder/

if [ -z "$1" ]; then
    echo "usage: ./bin/run-program.sh path/to/program/folder/" >&2
    exit 1
fi

# The program inherits this open end of the calls pipe, so a caller that reads
# the pipe until it closes also reads the program's calls.
if [ -n "${INTEROP_CALLS:-}" ]; then
    exec 9> "${INTEROP_CALLS}"
    printf '@launched\ttests.results_per_test\tprograms.stdout\tprograms.executed_lines\n' >&9
fi

cd "$1" || exit 1

source /opt/test-runner/bin/jvm-options.sh
library=$(echo /opt/scala/maven2/org/scala-lang/scala-library/*/scala-library-*.jar)
classes=$(mktemp -d)
trap 'rm -r "${classes}"' EXIT

# We compile in the warm JVM saved by bin/checkpoint.sh, as bin/run.sh does, so the
# compiler is already loaded. The JVM stops when the compile ends.
java -XX:CRaCRestoreFrom="${checkpoint_dir}" -XX:CRaCEngineOptions=log_level=error \
    dotty.tools.dotc.Main -color:never -classpath "${library}" -d "${classes}" ./*.scala || exit $?

# The program runs in a new JVM, so it sees the caller's environment and nothing of the test runner.
# The agent rewrites the classes from Main.scala as they load, so they report each line they run
# (see docs/programs/executed_lines.md). It saves starting a second JVM to rewrite them after the compiler.
java -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:-UsePerfData -javaagent:/opt/test-runner/line-trace.jar=Main.scala \
    -classpath "${classes}:${library}" main
