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
# Screen voice needs its separate consent, then Android accessibility guidance.
tap 'text="Continue"' || tap 'text="CONTINUE"'
sleep 2; shot screen-agent-permission
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell cat /sdcard/ui.xml | grep -qi 'restricted setting' || { echo 'Screen control permission guidance missing'; exit 1; }
# Back dismisses the Screen control consent and returns to Settings; its
# back arrow returns to chat. The old hamburger is hidden in messenger mode.
adb shell input keyevent 4; sleep 1
tap 'content-desc="Back to the chat"' || { shot history-settings-back-missing; echo 'Settings back arrow missing after consent'; exit 1; }
sleep 1
tap 'content-desc="More options"' || { shot history-menu-missing; echo 'More options missing after consent'; exit 1; }
sleep 1
tap 'text="Chat history"' || {
  adb shell input swipe 260 520 260 180 300; sleep 1
  tap 'text="Chat history"' || { shot history-option-missing; echo 'Chat history option missing'; exit 1; }
}
sleep 2; shot drawer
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
# The settings landing page must expose each section without losing the
# legacy controls behind the Phone page.
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell cat /sdcard/ui.xml > "$OUT/ui-settings-home.xml"
python3 - "$OUT/ui-settings-home.xml" <<'PYSETTINGS'
import sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
desc = {n.get('content-desc') for n in root.iter()}
for label in ('Voice', 'Model', 'Phone', 'Privacy', 'Theme', 'About me'):
    assert label in desc, label
PYSETTINGS
tap 'content-desc="Voice"'; sleep 1
shot settings-voice
# This page now has wake controls above speech rate. Scroll instead of
# assuming that Speaking speed fits on the first small-screen viewport.
voice_speed=
for _ in $(seq 1 6); do
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb shell cat /sdcard/ui.xml > "$OUT/ui-settings-voice.xml"
  if grep -q 'content-desc="Speaking speed"' "$OUT/ui-settings-voice.xml"; then voice_speed=1; break; fi
  adb shell input swipe 160 520 160 200 300; sleep 1
done
[ -n "$voice_speed" ] || { shot settings-voice-speed-missing; echo 'Voice speaking-speed setting missing'; exit 1; }
shot settings-voice-speed
# Use the visible in-app back arrow first; the system Back may first dismiss
# an IME left open by the earlier history-search test.
tap 'content-desc="Back to the chat"'; sleep 1
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell cat /sdcard/ui.xml > "$OUT/ui-settings-return.xml"
python3 - "$OUT/ui-settings-return.xml" <<'PYRETURN'
import sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
assert any(n.get('content-desc') == 'Phone' for n in root.iter()), 'settings arrow did not return home'
PYRETURN
# Also check Android Back once any lingering IME is dismissed.
tap 'content-desc="Voice"'; sleep 1
adb shell input keyevent 4; sleep 1
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell cat /sdcard/ui.xml > "$OUT/ui-settings-system-back.xml"
if ! python3 - "$OUT/ui-settings-system-back.xml" <<'PYSYSTEM'
import sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
sys.exit(0 if any(n.get('content-desc') == 'Phone' for n in root.iter()) else 1)
PYSYSTEM
then
  # A first Back can be consumed by Android's keyboard. A second must navigate.
  adb shell input keyevent 4; sleep 1
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb shell cat /sdcard/ui.xml > "$OUT/ui-settings-system-back.xml"
  python3 - "$OUT/ui-settings-system-back.xml" <<'PYSYSTEM2'
import sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
assert any(n.get('content-desc') == 'Phone' for n in root.iter()), 'system back did not return to settings home'
PYSYSTEM2
fi
echo 'settings-home-and-voice=PASS'
tap 'content-desc="Back to the chat"'; sleep 2
# Serve the real call page through adb reverse. No Gemini key is used; this
# captures the connection/error state, not a successful voice call.
TMP=$(mktemp -d)
cp gvoice/server.py gvoice/index.html gvoice/build-memory.py gvoice/memory.txt "$TMP/"
HOME="$TMP" python3 "$TMP/server.py" 8765 > "$OUT/ui-call-server.log" 2>&1 &
SERVER=$!
trap 'kill "$SERVER" 2>/dev/null || true; adb shell "run-as $PKG rm -f files/call-ui-fixture.html" >/dev/null 2>&1 || true; adb reverse --remove tcp:8765 >/dev/null 2>&1 || true; rm -rf "$TMP"' EXIT
adb reverse tcp:8765 tcp:8765
sleep 2
tap 'content-desc="Call Termant"'; sleep 2; shot call-connecting-no-key
adb shell input keyevent 4; sleep 3
adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow
# A real request starts work; the launcher must not acquire a top capsule.
tap 'class="android.widget.EditText"'; adb shell input text 'Please%swrite%sa%sshort%sstory';
tap 'content-desc="Send"'; adb shell input keyevent 3; sleep 3; shot background-task-no-capsule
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
# Debuggable APK only: the production build always serves its packaged trusted page.
adb shell "run-as $PKG sh -c 'cat > files/call-ui-fixture.html'" < "$TMP/index.html"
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
  # A live call stays alive when the user returns to chat. The test page is
  # simulated: it validates Android activity navigation, not Gemini audio.
  adb shell input keyevent 4; sleep 3
  adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity' | grep -q 'MainActivity' || { echo 'Back did not return to chat'; exit 1; }
  # Accessibility dumps can race the once-a-second banner update. Retry the
  # actual tap briefly, and preserve the dump if it still cannot be found.
  returned=
  for _ in $(seq 1 5); do
    if tap 'content-desc="Return to call"'; then returned=1; break; fi
    sleep 1
  done
  if [ -z "$returned" ]; then
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
    adb shell cat /sdcard/ui.xml > "$OUT/ui-call-banner-missing.xml" 2>/dev/null || true
    shot call-banner-missing; echo 'Live call banner missing'; exit 1
  fi
  sleep 3
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb shell cat /sdcard/ui.xml | grep -q 'Simulation - no live call' || { shot call-return-failed; echo 'Returning to call lost the existing page'; exit 1; }
  echo 'simulated-call-return=PASS'
  adb shell input keyevent 3; sleep 2; shot call-pill-compact-SIMULATED
  # The old top pill was removed; do not tap the status bar or imply an expanded pill.
  sleep 1; shot call-dock-SIMULATED
else
  echo 'Simulated call screen not found'; exit 1
fi
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
adb pull /sdcard/ui.xml "$OUT/ui-last.xml" >/dev/null 2>&1 || true
echo 'UI screenshot run finished. SIMULATED images do not show a live call.'
adb shell "run-as $PKG rm -f files/call-ui-fixture.html"

# Real reply UI, fake saved chat and a local generated tone: this is not Gemini
# and does not demonstrate a real persona voice or network request.
kill "$SERVER" 2>/dev/null || true
adb reverse --remove tcp:8765 >/dev/null 2>&1 || true
REPLY_DELAY=3 AUDIO_SECONDS=12 python3 android/ci/voice-preview-fixture/fake_reply_server.py 18765 > "$OUT/ui-reply-ui-server.log" 2>&1 &
SERVER=$!
adb reverse tcp:8765 tcp:18765
adb shell am force-stop "$PKG"
# The message was written as Friday; changing the current picker to Ultron
# must send Ultron to the reply voice endpoint when Listen is tapped.
adb shell "run-as $PKG cat shared_prefs/termant.xml" > "$TMP/reply-prefs.xml"
python3 - "$TMP/reply-prefs.xml" <<'PYPREF'
import sys, xml.etree.ElementTree as ET
path = sys.argv[1]
tree = ET.parse(path); root = tree.getroot()
for item in list(root):
    if item.get('name') == 'persona': root.remove(item)
node = ET.SubElement(root, 'string', {'name': 'persona'}); node.text = 'ultron'
tree.write(path, encoding='utf-8', xml_declaration=True)
PYPREF
adb shell "run-as $PKG sh -c 'cat > shared_prefs/termant.xml'" < "$TMP/reply-prefs.xml"
printf '%s' '{"id":"c987654321","title":"Voice UI fixture","messages":[{"user":true,"text":"Please read this reply"},{"user":false,"text":"This is a simulated reply. The test audio is a tone, not a real voice.","persona":"friday","ms":1200}]}' | adb shell "run-as $PKG sh -c 'cat > files/chat.json'"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 6
tap 'text="Listen"' || { shot reply-voice-not-found-SIMULATED; echo 'Listen control missing'; exit 1; }
# This test deliberately uses the fake existing voice, not a model download.
tap 'text="Use current voice"' || tap 'text="USE CURRENT VOICE"' || true
sleep 0.5; shot reply-voice-preparing-SIMULATED
sleep 4; shot reply-voice-playing-SIMULATED
tap 'text="Pause"' || { echo 'Reply audio did not reach playing state'; exit 1; }
sleep 1; shot reply-voice-paused-SIMULATED
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell cat /sdcard/ui.xml | grep -q 'text="Play"' || { echo 'Paused reply did not offer Play'; exit 1; }
tap 'text="Play"'; sleep 1

grep -q '^persona=ultron$' "$OUT/ui-reply-ui-server.log" || { echo 'Listen did not use the selected persona'; exit 1; }

# The persona list is exercised after the voice fixture, with synthetic data only.
tap 'content-desc="Chats"' || { echo 'Chats back button missing'; exit 1; }
sleep 2; shot persona-chats
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell cat /sdcard/ui.xml > "$OUT/ui-persona-chats.xml"
python3 - "$OUT/ui-persona-chats.xml" <<'PYHOME'
import sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
descriptions = {node.get('content-desc') for node in root.iter()}
for name in ('Termant', 'Ultron', 'Jarvis', 'Miss Minute', 'Friday'):
    assert 'Open ' + name + ' chat' in descriptions, name
PYHOME
tap 'content-desc="Open Friday chat"' || { echo 'Friday chat row missing'; exit 1; }
sleep 2
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell cat /sdcard/ui.xml > "$OUT/ui-friday.xml"
python3 - "$OUT/ui-friday.xml" <<'PYFRIDAY'
import sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
assert any(n.get('text') == 'Friday' for n in root.iter()), 'Friday heading missing'
assert any(n.get('content-desc') == 'Call Termant' for n in root.iter()), 'call control missing'
assert any(n.get('content-desc') == 'Screen control' for n in root.iter()), 'screen control missing'
assert any('Start a conversation with Friday' in n.get('text', '') for n in root.iter()), 'empty messenger view missing'
PYFRIDAY
shot persona-friday
tap 'content-desc="Chats"'; sleep 1
tap 'content-desc="Search personas"'; adb shell input text 'Miss'; sleep 1
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell cat /sdcard/ui.xml > "$OUT/ui-persona-filter.xml"
python3 - "$OUT/ui-persona-filter.xml" <<'PYFILTER'
import sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
rows = [n.get('content-desc', '') for n in root.iter() if n.get('content-desc', '').startswith('Open ') and n.get('content-desc', '').endswith(' chat')]
assert rows == ['Open Miss Minute chat'], rows
PYFILTER
echo 'persona-navigation-and-filter=PASS (synthetic conversations)'
