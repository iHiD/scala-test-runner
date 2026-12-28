#!/usr/bin/env sh

# Synopsis:
# Build stdout-per-line.jar, the agent that sends each print of a program as a stdout_written event.
# It runs while the Docker image is built, and needs a JDK.

# Arguments:
# $1: path of the jar to write

# Example:
# sh stdout-per-line/build.sh /opt/test-runner/stdout-per-line.jar

set -e

src=$(cd "$(dirname "$0")" && pwd)/src
work=$(mktemp -d)

mkdir "${work}/classes"
javac --release 21 -nowarn -d "${work}/classes" "${src}"/stdoutperline/*.java
printf 'Premain-Class: stdoutperline.Agent\n' > "${work}/manifest.txt"
jar cfm "$1" "${work}/manifest.txt" -C "${work}/classes" .
rm -r "${work}"
