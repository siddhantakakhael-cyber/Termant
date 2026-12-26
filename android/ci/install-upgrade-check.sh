#!/usr/bin/env bash
# Run only on a disposable, rooted Android emulator. Check the actual public
# v0.45.0 release and the new release APK, not the debuggable test build.
set -euo pipefail
OUT=${1:-ci-out}
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Set ANDROID_HOME}}
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
mkdir -p "$OUT"
OLD="$OUT/previous-release.apk"
cleanup() {
  rm -f "$OLD"
  adb uninstall com.termant.app >/dev/null 2>&1 || true
  adb unroot >/dev/null 2>&1 || true
  adb wait-for-device >/dev/null 2>&1 || true
}
trap cleanup EXIT
curl --fail --location --retry 3 --retry-all-errors --max-time 300 \
  'https://github.com/siddhantakakhael-cyber/Termant/releases/download/v0.45.0/Termant.apk' -o "$OLD"
[ "$(wc -c < "$OLD")" -eq 45705141 ] || { echo 'Previous release download has unexpected size'; exit 1; }
for apk in "$OLD" android/Termant.apk; do
  unzip -tq "$apk" >/dev/null
  "$BT/apksigner" verify --verbose --print-certs "$apk" > "$OUT/ui-$(basename "$apk").signature.txt"
  "$BT/aapt" dump badging "$apk" > "$OUT/ui-$(basename "$apk").badging.txt"
  grep -q "package: name='com.termant.app'" "$OUT/ui-$(basename "$apk").badging.txt"
  grep -q "'arm64-v8a'" "$OUT/ui-$(basename "$apk").badging.txt"
  echo "$(sha256sum "$apk")"
done
echo 'Verifying APK certificate output:'
cat "$OUT/ui-previous-release.apk.signature.txt" "$OUT/ui-Termant.apk.signature.txt"
# apksigner 36 prints "V3.0 Signer:" while earlier versions print
# "Signer #1". Compare the actual certificate digests, not that prefix.
for file in "$OUT/ui-previous-release.apk.signature.txt" "$OUT/ui-Termant.apk.signature.txt"; do
  grep -Eq '^Number of signers: 1$' "$file" || { echo "Expected one signer in $file"; exit 1; }
done
old_cert=$(sed -n 's/^.*certificate SHA-256 digest: *//p' "$OUT/ui-previous-release.apk.signature.txt" | sort -u)
new_cert=$(sed -n 's/^.*certificate SHA-256 digest: *//p' "$OUT/ui-Termant.apk.signature.txt" | sort -u)
[[ "$old_cert" =~ ^[0-9a-fA-F]{64}$ && "$new_cert" =~ ^[0-9a-fA-F]{64}$ ]] || { echo 'Could not read both signer certificates'; exit 1; }
[ "$old_cert" = "$new_cert" ] || { echo 'APK signing certificates differ'; exit 1; }
echo 'APK certificates match; installing the previous release'
# No real user data: place dummy app-private files, then verify they survive an update.
adb install "$OLD"
adb root >/dev/null
adb wait-for-device
[ "$(adb shell id -u | tr -d '\r')" = 0 ] || { echo 'Emulator is not rooted'; exit 1; }
DIR=/data/user/0/com.termant.app
owner=$(adb shell stat -c %u:%g "$DIR" | tr -d '\r')
adb shell "mkdir -p '$DIR/shared_prefs' '$DIR/files/rootfs/root/.config/termant'; printf '%s' '<map><string name=\"theme\">dark</string></map>' > '$DIR/shared_prefs/termant.xml'; printf '%s' synthetic-key-not-real > '$DIR/files/rootfs/root/.config/termant/keys.env'; chown -R '$owner' '$DIR/shared_prefs' '$DIR/files'"
adb install -r android/Termant.apk
[ "$(adb shell cat "$DIR/shared_prefs/termant.xml" | tr -d '\r')" = '<map><string name="theme">dark</string></map>' ]
[ "$(adb shell cat "$DIR/files/rootfs/root/.config/termant/keys.env" | tr -d '\r')" = synthetic-key-not-real ]
expected_code=$(sed -n 's/.*android:versionCode="\([0-9][0-9]*\)".*/\1/p' android/AndroidManifest.xml | head -1)
[ -n "$expected_code" ]
adb shell dumpsys package com.termant.app | grep -q "versionCode=$expected_code "
echo 'release-APK-archive-signature-and-update=PASS'
