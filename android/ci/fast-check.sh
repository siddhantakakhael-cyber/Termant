#!/bin/bash
# The fast answer (android/src/com/termant/app/Fast.java) run on the host's
# own JDK: the question filter, the request it makes, the stored key it
# reads, and the model's stream lines. Runs on any Linux with a JDK.
#   fast-check.sh    prints PASS/FAIL lines and a RESULT line
set -u
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../.." && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$root/ci-out"
run() {
    command -v javac >/dev/null 2>&1 || { echo "RESULT: FAIL (no javac)"; exit 2; }
    javac -nowarn -d "$work/classes" "$here/../src/com/termant/app/Fast.java" "$here/FastTest.java" \
        || { echo "RESULT: FAIL (compile)"; exit 1; }
    java -cp "$work/classes" com.termant.app.FastTest
}
run 2>&1 | tee "$root/ci-out/fast-check.log"
exit "${PIPESTATUS[0]}"
