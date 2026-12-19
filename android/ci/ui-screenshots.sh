#!/usr/bin/env bash
# Capture real UI on an emulator, independently of the longer functional suite.
set -eu
OUT=${1:-ci-out}; PKG=com.termant.app
mkdir -p "$OUT"
shot() { adb exec-out screencap -p > "$OUT/ui-$1.png"; }
tap() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  local bounds
  bounds=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -F "$1" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]*' | tr '\n' ' ') || return 1
  set -- $bounds; [ $# -eq 4 ] || return 1
  adb shell input tap $((($1+$3)/2)) $((($2+$4)/2))
}
run_as() { adb shell run-as "$PKG" "$@"; }
sleep 15
adb install -g android/Termant-debug.apk
adb shell "run-as $PKG mkdir -p shared_prefs"
printf '%s\n' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>" '<map>' '    <string name="lang">en</string>' '    <boolean name="care_on" value="false" />' '</map>' | adb shell "run-as $PKG sh -c 'cat > shared_prefs/termant.xml'"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
for _ in $(seq 1 180); do
  if run_as test -f files/installed; then break; fi
  sleep 4
done
run_as test -f files/installed || { shot setup-incomplete; echo 'Ubuntu setup did not finish'; exit 1; }
sleep 12
shot chat
# Regression: the real chat mic callback must not recurse and kill the app.
# The emulator may not have a speech service/model; that is an allowed outcome.
adb logcat -c
pid_before=$(adb shell pidof "$PKG" | tr -d '\r')
tap 'content-desc="Speak"'; sleep 2
pid_after=$(adb shell pidof "$PKG" | tr -d '\r')
[ -n "$pid_before" ] && [ "$pid_before" = "$pid_after" ] || { echo 'Chat mic crashed or restarted the app'; exit 1; }
if adb logcat -d -s AndroidRuntime:E | grep -q "FATAL EXCEPTION"; then echo 'Chat mic caused a fatal exception'; exit 1; fi
adb shell input keyevent 4; sleep 1
# Back may have closed a speech/permission window, or the activity itself.
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null; sleep 2
shot composer-after-mic
tap 'content-desc="More options"'; sleep 2; shot three-dot
tap 'text="Screen agent"'; sleep 2; shot screen-agent-consent
# Explicit choice must select tool-capable Agent mode, then show Android permission guidance.
tap 'text="Use Screen agent"' || tap 'text="USE SCREEN AGENT"'
sleep 2; shot screen-agent-permission
run_as cat shared_prefs/termant.xml | grep -q '<string name="chat_mode">agent</string>' || { echo 'Screen agent did not select Agent mode'; exit 1; }
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell cat /sdcard/ui.xml | grep -qi 'restricted setting' || { echo 'Screen control permission guidance missing'; exit 1; }
adb shell input keyevent 4; sleep 1
tap 'content-desc="Back to the chat"'; sleep 2
tap 'content-desc="Menu"'; sleep 2; shot drawer
# The keyboard must not squeeze the history results out of the drawer.
tap 'content-desc="Search chats"'; adb shell input text 'qzxnosuchchat'; sleep 2
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
shot drawer-search-keyboard
adb shell cat /sdcard/ui.xml | grep -q 'Nothing found for' || { echo 'History search is hidden by the keyboard'; exit 1; }
if adb shell cat /sdcard/ui.xml | grep -q 'content-desc="Settings"'; then
  echo 'Drawer footer did not yield space to keyboard search'; exit 1
fi
adb shell input keyevent 4; sleep 1
tap 'content-desc="Settings"'; sleep 2; shot settings
tap 'content-desc="Back to the chat"'; sleep 2
# Serve the real call page through adb reverse. No Gemini key is used; this
# captures the connection/error state, not a successful voice call.
TMP=$(mktemp -d)
cp gvoice/server.py gvoice/index.html gvoice/build-memory.py gvoice/memory.txt "$TMP/"
HOME="$TMP" python3 "$TMP/server.py" 8765 > "$OUT/ui-call-server.log" 2>&1 &
SERVER=$!
trap 'kill "$SERVER" 2>/dev/null || true; adb reverse --remove tcp:8765 >/dev/null 2>&1 || true; rm -rf "$TMP"' EXIT
adb reverse tcp:8765 tcp:8765
sleep 2
tap 'content-desc="Call Termant"'; sleep 2; shot call-connecting-no-key
adb shell input keyevent 4; sleep 3
adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow
# A real request starts work: the capsule is captured on the launcher during startup.
tap 'class="android.widget.EditText"'; adb shell input text 'Please%swrite%sa%sshort%sstory';
tap 'content-desc="Send"'; adb shell input keyevent 3; sleep 3; shot capsule-working
# On this 320px emulator, the compact pill is centered just below the status bar.
adb shell input tap 150 42; adb shell input tap 150 42; adb shell input tap 150 42
sleep 2; shot capsule-expanded
sleep 2
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null; sleep 3
# For the active-call and call-pill images only, the temporary server copy
# simulates a live state. No microphone, API key or connection is involved.
python3 - "$TMP/index.html" <<'PYFIXTURE'
import sys
p = sys.argv[1]
s = open(p).read()
old = "if (mode === 'call' && AUTOSTART) beginCall();"
new = "if (mode === 'call' && AUTOSTART) { S.inCall = true; screen('call'); $('status').textContent = 'Simulation - no live call'; onTranscript('me', 'Is folder mein kitni files hain?'); showCallResult('42 files found'); tellApp('in-call'); }"
assert old in s
open(p, 'w').write(s.replace(old, new))
PYFIXTURE
tap 'content-desc="Call Termant"'
# A cold WebView may need several seconds before its page appears.
ready=
for _ in $(seq 1 15); do
  sleep 2
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
  if adb shell cat /sdcard/ui.xml | grep -q 'Simulation - no live call'; then ready=1; break; fi
done
if [ -n "$ready" ]; then
  shot call-SIMULATED
  adb shell input keyevent 3; sleep 2; shot call-pill-compact-SIMULATED
  adb shell input tap 150 42; sleep 1; shot call-pill-expanded-SIMULATED
else
  echo 'Simulated call screen not found: call pill screenshots skipped.'
fi
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
adb pull /sdcard/ui.xml "$OUT/ui-last.xml" >/dev/null 2>&1 || true
echo 'UI screenshot run finished. SIMULATED images do not show a live call.'
