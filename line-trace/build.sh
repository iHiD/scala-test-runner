#!/usr/bin/env sh

# Synopsis:
# Build line-trace.jar, which rewrites a program's classes to report each line it runs.
# It runs while the Docker image is built, and needs a JDK and the network.

# Arguments:
# $1: path of the jar to write

# Example:
# sh line-trace/build.sh /opt/test-runner/line-trace.jar

set -e

asm_version=9.11.1
src=$(cd "$(dirname "$0")" && pwd)/src
work=$(mktemp -d)

download() {
    url="https://repo1.maven.org/maven2/org/ow2/asm/$1/${asm_version}/$1-${asm_version}.jar"
    if command -v curl > /dev/null; then
        curl -fsSL -o "${work}/$1.jar" "${url}"
    else
        wget -q -O "${work}/$1.jar" "${url}"
    fi
    echo "$2  ${work}/$1.jar" | sha256sum -c - > /dev/null
}

download asm ae4e6e10d59d0a1500317764b21881ad883f8550e33c66e6142f7032c6fb566c
download asm-tree 2b15c3c1b288a9fad3bb2cd6d988ba9521554914ed1f2a2029141fa3f483154a
download asm-analysis 3a91769287d0a186333d6e384e5d4eec37e4b8f705dcf920ff4aea4cc452fac2

mkdir "${work}/classes"
javac --release 21 -nowarn -cp "${work}/asm.jar:${work}/asm-tree.jar:${work}/asm-analysis.jar" -d "${work}/classes" "${src}"/linetrace/*.java
# The rewriter and ASM go in the same jar as the classes the rewritten program calls, so there is one file to carry.
(cd "${work}/classes" && for jar in asm asm-tree asm-analysis; do jar xf "${work}/${jar}.jar" org; done)
printf 'Premain-Class: linetrace.Rewriter\n' > "${work}/manifest.txt"
jar cfm "$1" "${work}/manifest.txt" -C "${work}/classes" .
rm -r "${work}"
