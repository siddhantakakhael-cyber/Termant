#!/usr/bin/env bash
# Emulator-only: the input and WhatsApp UI are synthetic, but the app's real
# partial scheduler, accessibility gestures and pointer overlay are exercised.
set -euo pipefail
OUT=${1:-ci-out}; ROOT=$(cd "$(dirname "$0")/../../.." && pwd)
FIX="$ROOT/android/ci/voice-preview-fixture"; TMP="$ROOT/android/out/preview-fixture"
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:?}}
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
JAR=$(ls "$SDK"/platforms/android-*/android.jar | sort -V | tail -1)
mkdir -p "$TMP" "$OUT"
make_apk() {
  local part=$1; local src=$2; local main=$3
  mkdir -p "$TMP/$part/classes" "$TMP/$part/dex"
  "$BT/aapt2" link -o "$TMP/$part/base.apk" -I "$JAR" --manifest "$FIX/$part/AndroidManifest.xml"
  javac -source 8 -target 8 -nowarn -bootclasspath "$JAR:$BT/core-lambda-stubs.jar" -d "$TMP/$part/classes" "$FIX/$part/"*.java
  "$BT/d8" --release --min-api 24 --lib "$JAR" --output "$TMP/$part/dex" $(find "$TMP/$part/classes" -name '*.class')
  cp "$TMP/$part/base.apk" "$TMP/$part/unsigned.apk"
  ( cd "$TMP/$part/dex" && zip -q "$TMP/$part/unsigned.apk" classes.dex )
  "$BT/zipalign" -f -p 4 "$TMP/$part/unsigned.apk" "$TMP/$part/aligned.apk"
  "$BT/apksigner" sign --key "$ROOT/android/keystore/testkey.pk8" --cert "$ROOT/android/keystore/testkey.pem" --out "$TMP/$part/test.apk" "$TMP/$part/aligned.apk"
}
make_apk app MockWhatsApp.java com/whatsapp/MockWhatsApp
make_apk test PreviewTest.java com/termant/previewfixture/PreviewTest
adb install -r -g "$ROOT/android/Termant-debug.apk" >/dev/null
adb install -r "$TMP/app/test.apk" >/dev/null
adb install -r "$TMP/test/test.apk" >/dev/null
# The host Hindi smoke leaves verified model files and recorded PCM for the
# Android JNI check. This is a disposable emulator, not a real microphone test.
INDIC="${RUNNER_TEMP:-/nonexistent}/indic-screen"
if [ -f "$INDIC/model.int8.onnx" ] && grep -q 'indic-host-smoke=PASS' "$OUT/ui-indic-smoke.log" 2>/dev/null; then
  adb shell run-as com.termant.app mkdir -p files/screen-indicconformer-hi-v1
  tar -C "$INDIC" -cf - model.int8.onnx tokens.txt | adb shell 'run-as com.termant.app tar -xf - -C files/screen-indicconformer-hi-v1'
  # Use app-private storage: scoped external storage can hide adb-created files
  # from the instrumented app, even when the shell can see them.
  adb shell run-as com.termant.app mkdir -p files/indic-test
  tar -C "$INDIC" -cf - sample.pcm | adb shell 'run-as com.termant.app tar -xf - -C files/indic-test'
fi
# If the real-model host smoke passed, also try the same model and public WAV on
# Android's x86_64 JNI runtime. This does not use a real microphone.
if [ -f "${RUNNER_TEMP:-/nonexistent}/nemotron-extracted/tokens.txt" ] &&
   grep -q 'nemotron-smoke=PASS' "$OUT/ui-nemotron-smoke.log" 2>/dev/null; then
  EXT=/sdcard/Android/data/com.termant.app/files/nemotron-test
  adb shell mkdir -p "$EXT"
  for f in encoder.int8.onnx decoder.int8.onnx joiner.int8.onnx tokens.txt; do
    adb push "${RUNNER_TEMP}/nemotron-extracted/$f" "$EXT/$f" >/dev/null
  done
  python3 - "$RUNNER_TEMP/nemotron-test.wav" "$TMP/sample.pcm" <<'PYTEST'
import sys, wave
with wave.open(sys.argv[1], 'rb') as w:
    assert w.getnchannels() == 1 and w.getsampwidth() == 2 and w.getframerate() == 16000
    open(sys.argv[2], 'wb').write(w.readframes(w.getnframes()))
PYTEST
  adb push "$TMP/sample.pcm" "$EXT/sample.pcm" >/dev/null
fi
# Pinned real offline reply model: exercised via the Android JNI, then removed
# by the fixture before the existing cloud/phone fallback playback checks.
REPLY_MODEL="${RUNNER_TEMP:-/nonexistent}/reply-model"
if [ -f "$REPLY_MODEL/model.tar.bz2" ]; then
  tar -C "$REPLY_MODEL" -cf - model.tar.bz2 | adb shell 'run-as com.termant.app tar -xf - -C files'
else
  echo 'pinned offline reply model missing' >&2; exit 1
fi
# CI supplies the pinned public archive to the isolated model installation test.
tar -C "$RUNNER_TEMP" -cf - hotword-kws.tar.bz2 | adb shell 'run-as com.termant.app tar -xf - -C files'
tar -xjf "$RUNNER_TEMP/hotword-kws.tar.bz2" -C "$TMP" --wildcards '*/test_wavs/0.wav'
python3 - "$TMP" "$TMP/hotword-test.pcm" <<'PYHOTWORD'
import pathlib, sys, wave
wav = next(pathlib.Path(sys.argv[1]).rglob('test_wavs/0.wav'))
with wave.open(str(wav), 'rb') as source:
    assert source.getnchannels() == 1 and source.getsampwidth() == 2 and source.getframerate() == 16000
    pathlib.Path(sys.argv[2]).write_bytes(source.readframes(source.getnframes()))
PYHOTWORD
tar -C "$TMP" -cf - hotword-test.pcm | adb shell 'run-as com.termant.app tar -xf - -C files'
# Fake device TTS generates tones only; test the no-key fallback without Google.
adb shell settings put secure tts_default_synth com.whatsapp
# Supply deterministic local tone data only; never a key or real Gemini audio.
python3 "$FIX/fake_reply_server.py" 18765 > "$OUT/ui-reply-audio-fixture.log" 2>&1 &
audio_server=$!
python3 "$FIX/fake_local_model.py" 18766 > "$OUT/ui-local-planner-fixture.log" 2>&1 &
local_server=$!
trap 'kill "$audio_server" "$local_server" 2>/dev/null || true; adb reverse --remove tcp:8765 >/dev/null 2>&1 || true; adb reverse --remove tcp:18114 >/dev/null 2>&1 || true' EXIT
adb reverse tcp:8765 tcp:18765 >/dev/null
adb reverse tcp:18114 tcp:18766 >/dev/null
sleep 1
adb shell input keyevent 82
adb logcat -c
# Starting instrumentation restarts its target process. Enable accessibility
# after that restart, so the service instance is in the instrumented process.
adb shell am instrument -w com.termant.previewfixture/com.termant.previewfixture.PreviewTest > "$OUT/ui-voice-preview-fixture.log" 2>&1 &
pid=$!
sleep 3
adb shell am start -W -n com.termant.app/.MainActivity >/dev/null
adb shell settings put secure accessibility_enabled 0
adb shell settings put secure enabled_accessibility_services com.termant.app/com.termant.app.ScreenService
adb shell settings put secure accessibility_enabled 1
shot=
for _ in $(seq 1 900); do # allow time for the recorded real-model decode first
  if adb logcat -d -s Termant:I | grep -q 'screen pointer: moving to actual tap'; then
    sleep 0.25 # allow Android to draw the real overlay before the screenshot
    adb exec-out screencap -p > "$OUT/ui-pointer-MOCK.png"
    shot=1; break
  fi
  kill -0 "$pid" 2>/dev/null || break
  sleep 0.1
done
wait "$pid" || true
cat "$OUT/ui-voice-preview-fixture.log"
adb logcat -d -s Termant:I AndroidRuntime:E > "$OUT/ui-voice-preview-logcat.txt" || true
grep -q 'android-offline-reply=PASS' "$OUT/ui-voice-preview-fixture.log" || { echo 'real offline reply model was not exercised on Android'; exit 1; }
grep -q 'preview=PASS' "$OUT/ui-voice-preview-fixture.log" || exit 1
grep -q 'dock-approval=PASS' "$OUT/ui-voice-preview-fixture.log" || { echo 'docked approval review was not exercised'; exit 1; }
grep -q 'hotword-model-install=PASS' "$OUT/ui-voice-preview-fixture.log" || exit 1
if [ -f "$INDIC/model.int8.onnx" ] && grep -q 'indic-host-smoke=PASS' "$OUT/ui-indic-smoke.log" 2>/dev/null; then
  grep -q 'android-indic=PASS' "$OUT/ui-voice-preview-fixture.log" || { echo 'real Hindi model was not exercised on Android'; exit 1; }
fi
grep -q 'local-action=done' "$OUT/ui-local-planner-fixture.log" || { echo 'local planner loopback not exercised'; exit 1; }
if grep -q '^persona=manager$' "$OUT/ui-reply-audio-fixture.log"; then echo 'offline playback unexpectedly called cloud'; exit 1; fi
grep -q 'persona=gf' "$OUT/ui-reply-audio-fixture.log" || { echo 'female persona not requested'; exit 1; }
grep -q 'persona=ultron' "$OUT/ui-reply-audio-fixture.log" || { echo 'ultron persona not requested'; exit 1; }
[ -n "$shot" ] || { echo 'actual pointer was not captured'; exit 1; }
echo 'voice preview emulator fixture passed (synthetic speech, mock WhatsApp)'
