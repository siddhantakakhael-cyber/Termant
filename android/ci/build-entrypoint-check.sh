#!/usr/bin/env bash
# Validate the real build entrypoint without requiring a local Android SDK.
set -euo pipefail
cd "$(dirname "$0")/../.."
bash -n android/build.sh android/build-real.sh
test -x android/build.sh || { echo 'build.sh is not executable'; exit 1; }
output=$(env -u ANDROID_HOME -u ANDROID_SDK_ROOT bash android/build.sh 2>&1) && {
  echo 'Expected build to require an Android SDK'; exit 1;
}
[[ "$output" == *'Set ANDROID_HOME to the Android SDK'* ]] || { echo "$output"; exit 1; }
echo 'Android build entrypoint: PASS'
