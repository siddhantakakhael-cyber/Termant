#!/usr/bin/env bash
# Host-side checks for the experimental policy. This does not build an APK.
set -euo pipefail
root="$(cd "$(dirname "$0")/../../.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
kotlinc "$root/android/src/com/termant/app/screenvoice/CommandDispatcher.kt" \
    "$root/android/ci/screenvoice/CommandDispatcherTest.kt" \
    -include-runtime -d "$tmp/screenvoice-tests.jar"
java -jar "$tmp/screenvoice-tests.jar"
