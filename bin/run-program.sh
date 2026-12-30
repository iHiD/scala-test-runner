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
# If the program doesn't compile, the error output and exit code are the compiler's,
# and the script sends an error_raised event to the caller for each error.
# If the program stops with an exception that nothing caught, the script also sends an error_raised event
# to the caller, then an error_frame_added event for each place in Main.scala that was running.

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
    printf '@launched\ttests.results_per_test\tprograms.stdout\tprograms.executed_lines\tprograms.structured_errors\tprograms.stdout_per_line\n' >&9
fi

runner_dir=$(cd "$(dirname "$0")/.." && pwd)

cd "$1" || exit 1

source /opt/test-runner/bin/jvm-options.sh
library=$(echo /opt/scala/maven2/org/scala-lang/scala-library/*/scala-library-*.jar)
classes=$(mktemp -d)
trap 'rm -r "${classes}"' EXIT

# We compile in the warm JVM saved by bin/checkpoint.sh, as bin/run.sh does, so the
# compiler is already loaded. The JVM stops when the compile ends.
# ProgramCompile prints the compiler's usual messages to the error output, and an event
# for each error to its output, which goes to the caller.
if [ -n "${INTEROP_CALLS:-}" ]; then exec 8>&9; else exec 8> /dev/null; fi
java -XX:CRaCRestoreFrom="${checkpoint_dir}" -XX:CRaCEngineOptions=log_level=error \
    ProgramCompile -color:never -classpath "${library}" -d "${classes}" ./*.scala >&8 || exit $?

# The program runs in a new JVM, so it sees the caller's environment and nothing of the test runner.
# The agent rewrites the classes from Main.scala as they load, so they report each line they run
# (see docs/programs/executed_lines.md). It saves starting a second JVM to rewrite them after the compiler.
# The second agent sends each print as an event (see docs/programs/stdout_per_line.md).
# The program's error output goes through a file, so an exception that nothing caught can be read from it.
# Only the end of a long error output is kept. When the caller stops the program with TERM,
# this script and the tail outlive it, so what the program wrote still reaches the error output.
error_output=$(mktemp)
exit_code_file=$(mktemp)
trap 'rm -r "${classes}" "${error_output}" "${exit_code_file}"' EXIT
trap true TERM
{
    { java -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:-UsePerfData -javaagent:/opt/test-runner/line-trace.jar=Main.scala \
        -javaagent:/opt/test-runner/stdout-per-line.jar=Main.scala -classpath "${classes}:${library}" main
      echo $? > "${exit_code_file}"; } 2>&1 1>&3 3>&- |
        (trap '' TERM; exec tail -c 1048576 > "${error_output}")
} 3>&1
exit_code=$(cat "${exit_code_file}")
cat "${error_output}" >&2

if [ -n "${exit_code}" ] && [ "${exit_code}" -ne 0 ] && [ -n "${INTEROP_CALLS:-}" ]; then
    awk -v entry=Main.scala -f "${runner_dir}/bin/program_errors.awk" "${error_output}" >&9
fi
exit "${exit_code:-143}"
