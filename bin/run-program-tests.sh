#!/usr/bin/env bash

# Synopsis:
# Test bin/run-program.sh by running the programs in program-tests/ with a
# stand-in for the caller on the other end of the two named pipes.

# Output:
# Outputs what differs from the expected calls, output and exit codes.

# Example:
# ./bin/run-program-tests.sh

exit_code=0
work_dir=$(mktemp -d)

# Runs a program, records each line it sends, and answers each one with the given reply.
# $1: program folder, $2: reply to each call
run_program() {
    rm -f "${work_dir}"/*
    mkfifo "${work_dir}/calls" "${work_dir}/replies"
    : > "${work_dir}/received"

    INTEROP_CALLS="${work_dir}/calls" INTEROP_REPLIES="${work_dir}/replies" \
        bin/run-program.sh "$1" > "${work_dir}/output" 2>&1 &
    program=$!

    # A program that never opens the pipes would leave these opens waiting, so they run in the background.
    (
        exec 3< "${work_dir}/calls" 4> "${work_dir}/replies"
        while IFS= read -r call <&3; do
            printf '%s\n' "${call}" >> "${work_dir}/received"
            case "${call}" in @*) continue ;; esac
            case "${call}" in
                program_started*) printf 'ok\n' >&4 ;;
                *) printf '%b\n' "$2" >&4 ;;
            esac
        done
    ) &
    caller=$!

    wait "${program}"
    program_exit_code=$?
    kill "${caller}" 2> /dev/null
    wait "${caller}" 2> /dev/null
}

check() {
    if [ "$2" != "$3" ]; then
        echo "$1: expected '$3', got '$2'"
        exit_code=1
    fi
}

echo "maze: comparing the calls to expected_calls.txt"
run_program program-tests/maze 'ok\ttrue'
diff "${work_dir}/received" program-tests/maze/expected_calls.txt || exit_code=1
check "maze: exit code" "${program_exit_code}" 0
check "maze: output" "$(cat "${work_dir}/output")" "Finished"

echo "maze: a failed call stops the program"
run_program program-tests/maze 'error\tYou walked into a wall'
check "maze, failed call: calls" "$(tr '\n\t' ', ' < "${work_dir}/received")" "@launched tests.results_per_test programs.stdout programs.stdout_per_line,program_started 0,move 2,"
check "maze, failed call: exit code" "${program_exit_code}" 1

echo "maze: a done reply ends the program"
run_program program-tests/maze 'done'
check "maze, done: calls" "$(tr '\n\t' ', ' < "${work_dir}/received")" "@launched tests.results_per_test programs.stdout programs.stdout_per_line,program_started 0,move 2,"
check "maze, done: exit code" "${program_exit_code}" 0

echo "output: comparing the prints and calls to expected_calls.txt"
run_program program-tests/output 'ok'
diff "${work_dir}/received" program-tests/output/expected_calls.txt || exit_code=1
check "output: exit code" "${program_exit_code}" 0
check "output: output" "$(cat "${work_dir}/output")" "$(printf 'Starting\nmoved\na\tb\\c\n3 moves\nfrom a lambda\nto stderr')"

echo "does-not-compile: the compiler's error and exit code come back"
run_program program-tests/does-not-compile 'ok'
check "does-not-compile: exit code" "${program_exit_code}" 1
grep -q "Type Mismatch Error: ./Main.scala:2:19" "${work_dir}/output" || {
    echo "output: comparing the prints and calls to expected_calls.txt"
run_program program-tests/output 'ok'
diff "${work_dir}/received" program-tests/output/expected_calls.txt || exit_code=1
check "output: exit code" "${program_exit_code}" 0
check "output: output" "$(cat "${work_dir}/output")" "$(printf 'Starting\nmoved\na\tb\\c\n3 moves\nfrom a lambda\nto stderr')"

echo "does-not-compile: the output has no compile error for line 2"
    cat "${work_dir}/output"
    exit_code=1
}

rm -r "${work_dir}"
exit ${exit_code}
