#!/usr/bin/env bash
# End-to-end test on an Android emulator: installs the APK, lets the app
# download and set up Ubuntu, then types commands into the terminal like a
# user would and checks that apt can install and run a package.
set -u
OUT="${1:-ci-out}"
PKG=com.termant.app
mkdir -p "$OUT"

shot() { adb exec-out screencap -p > "$OUT/$1.png" || true; }
run_as() { adb shell run-as "$PKG" "$@"; }
fake_model=
fake_draw=
fake_apilayer=
finish() {
  shot "final"
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1
  adb logcat -d -t 4000 > "$OUT/logcat.txt" 2>&1 || true
  [ -n "$fake_model" ] && kill "$fake_model" 2>/dev/null  # a test that leaves it running keeps the job open
  [ -n "$fake_draw" ] && kill "$fake_draw" 2>/dev/null
  [ -n "$fake_apilayer" ] && kill "$fake_apilayer" 2>/dev/null
  echo "RESULT: $1" | tee "$OUT/verdict.txt"
  [ "$1" = PASS ]
  exit $?
}
wait_for_end() { # <file in app data> <tries of 5 s>
  for _ in $(seq 1 "$2"); do
    run_as grep -q TERMANT-TEST-END "$1" 2>/dev/null && return 0
    sleep 5
  done
  return 1
}
type_line() { adb shell input text "$1"; adb shell input keyevent 66; }
tap_on() { # <text that identifies the element in the UI dump>
  # the card goes away before the read, so a read that fails is a miss, not a tap at
  # the place of the screen that was there last time
  adb shell rm -f /sdcard/ui.xml
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  set -- $(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep "$1" | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]*' | tr '\n' ' ')
  [ $# -eq 4 ] || return 1
  adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
}
# Current chat actions are in the three-dot menu. Open the same history
# drawer used by the older layout; its Settings and Chat options remain tested.
open_chat_menu() {
  tap_on 'content-desc="More options"' || tap_on 'content-desc="Aur vikalp"'
}
open_history() {
  open_chat_menu || return 1
  sleep 1
  tap_on 'text="Chat history"' || tap_on 'text="Purani chats"' || {
    adb shell input swipe 260 520 260 180 300; sleep 1
    tap_on 'text="Chat history"' || tap_on 'text="Purani chats"'
  }
}
start_new_chat() {
  tap_on 'content-desc="Start a new chat"' && return 0
  open_chat_menu || return 1
  sleep 1
  tap_on 'text="New chat"' || tap_on 'text="Nayi chat"'
}
# Both the chat header and Home expose the terminal through More options.
open_terminal() {
  tap_on 'content-desc="Open the Ubuntu terminal"' && return 0
  tap_on 'content-desc="More options"' || return 1
  tap_on 'text="Open the Ubuntu terminal"' || tap_on 'text="Ubuntu terminal"'
}
# Phone settings is a detail page. Back first returns to Settings home,
# and a second Back returns to the chat that opened it.
leave_phone_settings() {
  tap_on 'content-desc="Back to the chat"' || return 1
  sleep 1
  tap_on 'content-desc="Back to the chat"'
}
wait_for_reply() { # <tries of 3 s>: the chat file has no empty reply once the agent is done
  for _ in $(seq 1 "$1"); do
    sleep 3
    run_as cat files/chat.json > "$OUT/chat.json" 2>/dev/null
    grep -q '"text":""' "$OUT/chat.json" || return 0
  done
  return 1
}

# If the emulator itself stops, every adb command would wait for it for ever:
# end the test instead, and say so.
(
  while sleep 30; do
    adb get-state >/dev/null 2>&1 && continue
    sleep 30
    adb get-state >/dev/null 2>&1 && continue
    echo "RESULT: FAIL the emulator stopped" > "$OUT/verdict.txt"
    pkill -f 'adb (shell|exec-out|logcat|pull|install)' 2>/dev/null
    kill $$
    exit 1
  done
) >/dev/null 2>&1 &
WATCH=$!
trap 'kill $WATCH 2>/dev/null' EXIT

# Give the freshly booted emulator a moment to bring its network up.
sleep 20

adb install -g android/Termant-debug.apk || finish "FAIL install"
adb logcat -c
# The app's texts are in Hindi unless Settings say otherwise; this test reads
# the English ones, and switches to Hindi itself at the end. Check-ins of the
# agent's own are off except in their own part: they would write into the
# chats of the other parts.
adb shell "run-as $PKG mkdir -p shared_prefs"
printf '%s\n' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>" '<map>' '    <string name="lang">en</string>' '    <boolean name="care_on" value="false" />' '</map>' \
  | adb shell "run-as $PKG sh -c 'cat > shared_prefs/termant.xml'"
run_as cat shared_prefs/termant.xml | grep -q 'name="lang">en<' || finish "FAIL could not choose English for the test"
adb shell am start -W -n "$PKG/.MainActivity"
sleep 6
shot 1-setup

echo "waiting for Ubuntu setup"
ok=
for _ in $(seq 1 180); do
  if run_as test -f files/installed; then ok=1; break; fi
  if adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb shell "grep -q 'Setup did not finish' /sdcard/ui.xml"; then
    break
  fi
  sleep 4
done
[ -n "$ok" ] || finish "FAIL setup did not finish"
sleep 8
shot 2-chat
# Depending on launch state, setup finishes in the Termant chat or on Home.
# Verify an actual chat composer rather than the removed Namaste placeholder.
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
if ! adb shell "grep -q 'content-desc=\"Send\"' /sdcard/ui.xml"; then
  tap_on 'content-desc="Open Termant chat"' || finish "FAIL the Termant chat was not present on Home"
  sleep 2
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
fi
adb shell "grep -q 'content-desc=\"Send\"' /sdcard/ui.xml" || finish "FAIL the Termant chat composer did not open"
open_terminal || finish "FAIL Terminal menu item not found"
sleep 5
shot 3-terminal

adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/t.sh'" < android/ci/guest-test.sh
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/t2.sh'" < android/ci/guest-test2.sh
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/t3.sh'" < android/ci/guest-test3.sh
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/t4.sh'" < android/ci/guest-test4.sh
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/t5.sh'" < android/ci/guest-test5.sh
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/learn-check.sh'" < android/ci/learn-check.sh
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/fake_web.py'" < android/ci/fake_web.py
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/team-check.sh'" < android/ci/team-check.sh
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/fake_model.py'" < android/ci/fake_model.py
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/kit-check.sh'" < android/ci/kit-check.sh
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/fake_draw.py'" < android/ci/fake_draw.py
# the pretend APILayer and its saved pages, for the kit check inside Ubuntu (unpacked in guest-test5.sh)
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/fake_apilayer.py'" < android/ci/fake_apilayer.py
tar -C android/ci -czf "$OUT/apilayer-pages.tgz" apilayer-pages
base64 -w 76 "$OUT/apilayer-pages.tgz" | adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/apilayer-pages.b64'"
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/t6.sh'" < android/ci/guest-test6.sh
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/t7.sh'" < android/ci/guest-test7.sh
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/t8.sh'" < android/ci/guest-test8.sh
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/t9.sh'" < android/ci/guest-test9.sh
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/t10.sh'" < android/ci/guest-test10.sh
type_line 'sh%st.sh'
wait_for_end files/rootfs/root/result.txt 180 || { shot 3-timeout; run_as cat files/rootfs/root/result.txt > "$OUT/result.txt"; finish "FAIL test script did not finish"; }
run_as cat files/rootfs/root/result.txt > "$OUT/result.txt"
type_line 'ls%s/'
sleep 3
shot 4-after-test
grep -q 'VERSION_ID="24.04"' "$OUT/result.txt" || finish "FAIL not Ubuntu 24.04"
grep -q '^Hello, world!' "$OUT/result.txt" || finish "FAIL installed package did not run"

echo "restarting the app"
adb shell am force-stop "$PKG"
sleep 2
adb shell am start -W -n "$PKG/.MainActivity"
sleep 10
open_terminal || finish "FAIL Terminal button not found after restart"
sleep 5
type_line 'sh%st2.sh'
wait_for_end files/rootfs/root/result2.txt 24 || { run_as cat files/rootfs/root/result2.txt > "$OUT/result2.txt"; finish "FAIL second start"; }
run_as cat files/rootfs/root/result2.txt > "$OUT/result2.txt"
shot 5-second-start
grep -q '^Hello, world!' "$OUT/result2.txt" || finish "FAIL package gone after restart"

echo "AI agent"
type_line 'sh%st3.sh'
wait_for_end files/rootfs/root/result3.txt 420 || { run_as cat files/rootfs/root/result3.txt > "$OUT/result3.txt"; shot 5-agent-timeout; finish "FAIL agent test did not finish"; }
run_as cat files/rootfs/root/result3.txt > "$OUT/result3.txt"
grep -q '^version-exit=0' "$OUT/result3.txt" || finish "FAIL OpenCode did not install or start"
# its download (about 120 MB) says how far it is, one line for every percent, for the chat to show
echo "agent-download-lines=$(grep -c '^Downloading the AI agent (OpenCode): [0-9]*%$' "$OUT/result3.txt")"
grep -q '^Downloading the AI agent (OpenCode): [0-9]*%$' "$OUT/result3.txt" || finish "FAIL the agent's download did not say how far it is"

echo "Phone control"
adb logcat -d -s Termant:I > "$OUT/phone-log.txt"
grep -q '^battery-exit=0' "$OUT/result3.txt" || finish "FAIL phone battery"
grep -q '^bad-alarm-exit=1' "$OUT/result3.txt" || finish "FAIL phone alarm accepted a wrong time"
grep -q '^termant ok' "$OUT/result3.txt" || finish "FAIL phone clipboard"
grep -q '^alarm-exit=0' "$OUT/result3.txt" || finish "FAIL phone alarm"
grep -q 'alarm 06:45 sent to the Clock app' "$OUT/phone-log.txt" || finish "FAIL alarm did not reach the Clock app"
grep -q 'ringing: CI-timer' "$OUT/phone-log.txt" || finish "FAIL timer did not ring"
# the agent's own hands: asking the model to set the alarm needs the model to choose
# the tool: reported, does not fail the test
if grep -q 'alarm 07:00 sent to the Clock app' "$OUT/phone-log.txt"; then
  echo "agent alarm: set" > "$OUT/agent-alarm.txt"
else
  echo "agent alarm: not set by the model" > "$OUT/agent-alarm.txt"
fi
cat "$OUT/agent-alarm.txt"
adb shell dumpsys alarm > "$OUT/dumpsys-alarm.txt" 2>&1

echo "Automation rules"
grep -q '^bad-rule-exit=1' "$OUT/result3.txt" || finish "FAIL rule with a wrong time was accepted"
grep -q '^bad-trigger-exit=1' "$OUT/result3.txt" || finish "FAIL rule with an unknown trigger was accepted"
grep -q '^rule-add-exit=0' "$OUT/result3.txt" || finish "FAIL phone rule add"
grep -q '^manual: .*20[0-9][0-9]' "$OUT/result3.txt" || finish "FAIL phone rule run"
grep -q '^timed-rule-ran' "$OUT/result3.txt" || finish "FAIL the timed rule did not run by itself"
grep -q '^volume-exit=0' "$OUT/result3.txt" || finish "FAIL phone volume"
grep -q '^bad-sms-exit=1' "$OUT/result3.txt" || finish "FAIL phone sms without text was accepted"
# The phone's hands: a WhatsApp draft and a call. The emulator has no WhatsApp, so the
# draft must say so; the call opens the dialer, ready for the user's green press.
grep -q '^bad-wa-exit=1' "$OUT/result3.txt" || finish "FAIL phone wa without a message was accepted"
grep -q '^bad-call-exit=1' "$OUT/result3.txt" || finish "FAIL phone call without a number was accepted"
grep -q '^wa-missing-exit=1' "$OUT/result3.txt" || finish "FAIL phone wa did not notice WhatsApp is missing"
grep -q '^call-exit=0' "$OUT/result3.txt" || finish "FAIL phone call did not open the dialer"
sleep 2
shot 5b-dialer
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
# the dialer shows the number with spaces ("+91 1234 567 890"), so strip them first
adb shell "tr -d ' ' < /sdcard/ui.xml" | grep -q "1234567890" || finish "FAIL the dialer does not show the number"
adb shell "grep -q 'content-desc=\"dial\"' /sdcard/ui.xml" || finish "FAIL the dialer has no dial button"
# one back press only leaves the dialer's home screen; close the dialer properly
adb shell am force-stop com.android.dialer
sleep 2
# Plug the charger in: the "charging" rule must write its file with nobody asking.
adb shell dumpsys battery unplug; sleep 4
adb shell dumpsys battery set ac 1; sleep 12
adb shell dumpsys battery reset
[ -n "$(run_as cat files/rootfs/root/charged.txt 2>/dev/null)" ] || finish "FAIL the charging rule did not run"

echo "Chat"
tap_on 'content-desc="Back to the chat"' || finish "FAIL Chat button not found"
sleep 3
tap_on 'class="android.widget.EditText"' || finish "FAIL message box not found"
sleep 2
adb shell input text 'mujhe%ssubah%s7%sbaje%sutha%sdena'
sleep 2
shot 6-chat-typing
tap_on 'content-desc="Send"' || finish "FAIL Send button not found"
sleep 4
shot 7-chat-thinking
wait_for_reply 60 || { shot 8-chat-timeout; finish "FAIL the chat got no reply"; }
sleep 2
shot 8-chat-reply
adb logcat -d -s Termant:I > "$OUT/phone-log.txt"
# the same wake-up ask through the chat: the reply must come (above), but running the
# alarm needs the model to choose the tool: reported, does not fail the test
if grep -q 'phone alarm 0*7:00' "$OUT/chat.json"; then
  echo "chat alarm: the agent ran phone alarm" > "$OUT/chat-alarm.txt"
else
  echo "chat alarm: the model did not run phone alarm" > "$OUT/chat-alarm.txt"
fi
cat "$OUT/chat-alarm.txt"
adb logcat -d -s Termant:I | grep 'activity:' > "$OUT/activity.txt"
cat "$OUT/activity.txt"
# running the command, and reaching the Clock app with it, needs the model to choose the
# tool: reported, does not fail the test (the tool itself is proven above with the direct
# phone alarm)
if grep -q 'activity: .*\(phone\|shell\)' "$OUT/activity.txt"; then
  echo "agent command: the app noticed a command from the agent" > "$OUT/chat-command.txt"
else
  echo "agent command: the model ran no command" > "$OUT/chat-command.txt"
fi
echo "alarms the agents sent to the Clock app: $(grep -c 'alarm 07:00 sent to the Clock app' "$OUT/phone-log.txt")" >> "$OUT/chat-command.txt"
cat "$OUT/chat-command.txt"

# A follow-up in the same conversation, and a coding request.
tap_on 'class="android.widget.EditText"' && sleep 2
adb shell input text 'Write%sa%sPython%sscript%sthat%sprints%s6%stimes%s7%sand%srun%sit'
sleep 1
tap_on 'content-desc="Send"'
if wait_for_reply 60; then echo "second chat message answered" > "$OUT/chat2.txt"; else echo "second chat message NOT answered" > "$OUT/chat2.txt"; fi
sleep 2
shot 9-chat-code

# Typing @ in the box offers the skills the agent learned on this phone; a pick
# points the message at one of them with @name.
adb shell "run-as $PKG sh -c 'mkdir -p files/rootfs/root/.config/termant/learned/skills && printf \"# ci-skill\\nwhat: A skill the test taught\\nlearned: 2026-12-04\\n---\\n1. Do the thing\\n\" > files/rootfs/root/.config/termant/learned/skills/ci-skill.md'" || finish "FAIL @: could not write the test skill"
tap_on 'class="android.widget.EditText"' || finish "FAIL @: message box not found"
sleep 2
adb shell input text '@'
sleep 2
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'text=\"Skills\"' /sdcard/ui.xml" || { shot 11a-skill-offer; finish "FAIL @: the offer of skills did not rise from the box"; }
adb shell "grep -q 'text=\"@ci-skill\"' /sdcard/ui.xml" || finish "FAIL @: the learned skill is not in the offer"
shot 11a-skill-offer
tap_on 'text="@ci-skill"' || finish "FAIL @: the skill cannot be picked"
sleep 1
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'text=\"@ci-skill \"' /sdcard/ui.xml" || { shot 11b-skill-picked; finish "FAIL @: the pick did not put @ci-skill in the box"; }
shot 11b-skill-picked
# the box is empty again, so the next message does not carry the old @.
# The offer never rises over a deletion, so the plain backspacings are safe.
tap_on 'class="android.widget.EditText"'
sleep 1
for _ in $(seq 1 20); do adb shell input keyevent 67; done
sleep 1
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'text=\"@ci-skill' /sdcard/ui.xml" && finish "FAIL @: the box kept the old @ after the letters were deleted"
run_as rm -f files/rootfs/root/.config/termant/learned/skills/ci-skill.md

echo "Rule from the chat"
tap_on 'class="android.widget.EditText"' && sleep 2
adb shell input text 'roz%sraat%s11%sbaje%sWiFi%sband%skaro'
sleep 1
tap_on 'content-desc="Send"'
wait_for_reply 60 || finish "FAIL chat: no reply to the rule request"
sleep 2
shot 10-chat-rule
run_as cat files/rules.json > "$OUT/rules.json"
# reading the rule out of the ask needs the model to choose the tool: reported, does not
# fail the test (the rule's own machinery is proven above with the direct phone rules)
if grep -q '"trigger":"at 23:00","command":"phone wifi off"' "$OUT/rules.json"; then
  echo "chat rule: the agent created the 23:00 Wi-Fi rule" > "$OUT/chat-rule.txt"
else
  echo "chat rule: the model did not create the 23:00 Wi-Fi rule" > "$OUT/chat-rule.txt"
fi
cat "$OUT/chat-rule.txt"
# which way the first three messages went: OpenCode started for the message, or the server Termant keeps
run_as cat files/rootfs/root/.cache/termant/server.history > "$OUT/server-history-3.txt" 2>/dev/null
echo "the first chat messages went: $(tr '\n' ';' < "$OUT/server-history-3.txt")"

echo "Model and workspace"
open_history || finish "FAIL menu button not found"
sleep 1
tap_on 'content-desc="Chat options"' || finish "FAIL Chat options not found in drawer"
sleep 1
tap_on 'content-desc="Model"' || finish "FAIL model chip not found"
sleep 12
shot 11-models
tap_on 'text="opencode/big-pickle"' || finish "FAIL model list did not show big-pickle"
sleep 2
open_history || finish "FAIL menu button not found"
sleep 1
tap_on 'content-desc="Chat options"' || finish "FAIL Chat options not found in drawer"
sleep 1
tap_on 'content-desc="Workspace folder"' || finish "FAIL workspace chip not found"
sleep 2
shot 12-workspaces
tap_on 'New folder' || finish "FAIL New folder not found"
sleep 2
tap_on 'class="android.widget.EditText"'; sleep 1
adb shell input text 'ci-project'
tap_on 'text="Save"' || tap_on 'text="SAVE"' || finish "FAIL Save not found"
sleep 2
run_as cat shared_prefs/termant.xml > "$OUT/prefs.xml"
grep -q 'opencode/big-pickle' "$OUT/prefs.xml" || finish "FAIL the chosen model was not saved"
grep -q '/root/ci-project' "$OUT/prefs.xml" || finish "FAIL the chosen workspace was not saved"
tap_on 'class="android.widget.EditText"' && sleep 2
adb shell input text 'Create%sa%sfile%snamed%snote.txt%scontaining%sthe%sword%shello'
sleep 1
tap_on 'content-desc="Send"'
wait_for_reply 60 || finish "FAIL chat: no reply with the chosen model and workspace"
sleep 2
shot 13-chat-workspace
# writing the file needs the model to choose the tool: reported, does not fail the test
# (the choice of the workspace itself is the prefs check above)
if run_as test -f files/rootfs/root/ci-project/note.txt; then
  echo "chat workspace: the agent worked in the chosen workspace" > "$OUT/chat-workspace.txt"
else
  echo "chat workspace: the model did not work in the chosen workspace" > "$OUT/chat-workspace.txt"
fi
cat "$OUT/chat-workspace.txt"

echo "Compare on Arena"
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb pull /sdcard/ui.xml "$OUT/compare-ui.xml" >/dev/null 2>&1
grep -q 'text="Compare on Arena"' "$OUT/compare-ui.xml" || { shot 13c-no-compare; finish "FAIL the answer has no Compare on Arena"; }
tap_on 'text="Compare on Arena"' || finish "FAIL the Compare on Arena chip could not be tapped"
sleep 8
adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity' > "$OUT/compare-arena.txt"
adb shell dumpsys activity activities | grep -m3 'arena.ai' >> "$OUT/compare-arena.txt"
grep -q "$PKG" "$OUT/compare-arena.txt" && finish "FAIL the compare chip did not open a browser"
grep -q 'arena.ai' "$OUT/compare-arena.txt" || finish "FAIL the compare chip was not given the arena.ai address"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 3

echo "Arena button"
open_history || finish "FAIL menu button not found"
sleep 1
tap_on 'content-desc="Chat options"' || finish "FAIL Chat options not found in drawer"
sleep 1
tap_on 'content-desc="Open Arena.ai in the browser"' || finish "FAIL Arena button not found"
sleep 8
shot 13b-arena
adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity' > "$OUT/arena.txt"
adb shell dumpsys activity activities | grep -m3 'arena.ai' >> "$OUT/arena.txt"
grep -q "$PKG" "$OUT/arena.txt" && finish "FAIL the Arena button did not open a browser"
grep -q 'arena.ai' "$OUT/arena.txt" || finish "FAIL the browser was not given the arena.ai address"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 3

# The tabs are gone: the chat is the app's face; the voice line still rides in the chat
adb shell pm grant "$PKG" android.permission.READ_CONTACTS >/dev/null 2>&1
sleep 1
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'content-desc=\\\"Contacts\\\"' /sdcard/ui.xml" && { shot 20-tabs; finish "FAIL the Contacts tab should be gone"; }
adb shell "grep -q 'content-desc=\\\"Calls\\\"' /sdcard/ui.xml" && { shot 20-tabs; finish "FAIL the Calls tab should be gone"; }
adb shell "grep -q 'content-desc=\\\"Call Termant\\\"' /sdcard/ui.xml" || { shot 20c-calls; finish "FAIL the chat does not offer a voice call"; }
# the voice's own hands at the bottom of the chat: the ear that listens, the speed of the line
adb shell "grep -q 'content-desc=\"Speak\"' /sdcard/ui.xml" || { shot 20d-voice-row; finish "FAIL the voice control is not at the bottom of the chat"; }
shot 20-tabs

echo "Settings"
open_history || finish "FAIL menu button not found"
sleep 1
tap_on 'content-desc="Settings"' || finish "FAIL Settings button not found"
sleep 1
tap_on 'content-desc="Phone"' || finish "FAIL the Settings Phone page did not open"
sleep 2
shot 14-settings
scroll_to() { # <content-desc of a Settings row>: scrolls down until it is on screen
  for _ in 1 2 3 4 5 6 7 8 9 10 11 12 13 14; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    adb shell "grep -q 'content-desc=.$1.' /sdcard/ui.xml" && return 0
    adb shell input swipe 160 450 160 250 400; sleep 1
  done
  return 1
}
# Open a collapsible Settings section and verify it actually expanded.
open_section() { # <uppercase localized heading>
  for _ in 1 2 3 4 5 6 7 8 9 10 11 12 13 14; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    if adb shell cat /sdcard/ui.xml | grep -Fq "text=\"▾ $1\""; then return 0; fi
    if adb shell cat /sdcard/ui.xml | grep -Fq "text=\"▸ $1\""; then
      tap_on "text=\"▸ $1\"" || return 1
      sleep 1
      adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
      adb shell cat /sdcard/ui.xml | grep -Fq "text=\"▾ $1\"" && return 0
      return 1
    fi
    adb shell input swipe 160 450 160 250 400; sleep 1
  done
  return 1
}
# The voice: one voice, the line's own Gemini voice; the speed and the reading stay in the settings.
open_section 'VOICE' || finish "FAIL the Voice section did not expand"
tap_on 'text="▾ VOICE"' || finish "FAIL the Voice section could not be collapsed"
sleep 1
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell cat /sdcard/ui.xml | grep -Fq 'text="▸ VOICE"' || finish "FAIL the Voice section did not collapse"
open_section 'VOICE' || finish "FAIL the Voice section did not reopen"
scroll_to 'Voice' || finish "FAIL the Voice row is not in Settings"
# the row's card can be in the dump with only its top edge on screen: the dump keeps
# the card and drops the words inside it, so one more small scroll puts the row's
# words on screen before reading them
adb shell input swipe 160 450 160 250 400; sleep 1
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'text=\"Gemini\"' /sdcard/ui.xml" || { shot 15b-voice; finish "FAIL the Voice row does not say Gemini"; }
shot 15b-voice
scroll_to 'Speaking speed' || { shot 15c-voice; finish "FAIL the voice settings are missing their speed"; }
# the reading's row sits below the speed's: one more scroll so the dump sees it
scroll_to 'Read replies aloud' || { shot 15c-voice; finish "FAIL the voice settings are missing their reading"; }
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'content-desc=\\\"Read replies aloud\\\"' /sdcard/ui.xml" \
    || { shot 15c-voice; finish "FAIL the voice settings are missing their reading"; }
shot 15c-voice
# The removed local-model row must not reappear while navigating Settings.
scroll_to_without_local() {
  for _ in 1 2 3 4 5 6 7 8 9 10 11 12 13 14; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    if adb shell "grep -q 'content-desc=.Local model.' /sdcard/ui.xml"; then
      finish "FAIL removed Local model row is visible"
    fi
    adb shell "grep -q 'content-desc=.$1.' /sdcard/ui.xml" && return 0
    adb shell input swipe 160 450 160 250 400; sleep 1
  done
  return 1
}
open_section 'TOOLS FOR THE AGENT' || finish "FAIL the Tools section did not expand"
scroll_to_without_local GitHub || finish "FAIL GitHub row not found in Settings"
shot 14-settings-tools
scroll_to 'Web search' || finish "FAIL Web search row not found in Settings"
scroll_to 'Screen control' || finish "FAIL Screen control row not found in Settings"
# the API and the models live on their own screen, one row under the look: back to the top
for _ in 1 2 3 4 5 6 7 8; do adb shell input swipe 160 120 160 620 400; sleep 1; done
tap_on 'content-desc="API &amp; Models"' || finish "FAIL the API and Models row is not in Settings"
sleep 2
scroll_to OpenRouter
tap_on 'content-desc="OpenRouter"' || finish "FAIL API key row not found"
sleep 2
tap_on 'class="android.widget.EditText"'; sleep 1
adb shell input text 'sk-or-v1-termant-ci-not-a-real-key'
tap_on 'text="Save"' || tap_on 'text="SAVE"' || finish "FAIL Save not found for the key"
sleep 2
adb shell input swipe 160 500 160 120 300; sleep 1
shot 15-settings-keys
adb shell input swipe 160 500 160 100 300; sleep 1
shot 16-settings-rules
run_as grep -q OPENROUTER_API_KEY files/rootfs/root/.config/termant/keys.env || finish "FAIL the API key was not saved"
tap_on 'content-desc="Back to the chat"' || finish "FAIL Back arrow not found in the API screen"
sleep 1
leave_phone_settings || finish "FAIL Back arrow not found in settings"
sleep 2
# the modes, one tap deep in the menu: the builder goes on, the plain chat comes back
open_history || finish "FAIL menu button not found for the modes"
sleep 1
tap_on 'content-desc="Chat options"' || finish "FAIL Chat options not found in drawer"
sleep 1
tap_on 'content-desc="Chat mode: Builder"' || finish "FAIL the modes are not in the menu"
sleep 1
shot 15d-mode-builder
run_as cat shared_prefs/termant.xml > "$OUT/prefs-mode.xml" 2>/dev/null
grep -q '<string name="chat_mode">builder</string>' "$OUT/prefs-mode.xml" || finish "FAIL the mode was not kept"
open_history || finish "FAIL menu button not found for the chat mode"
sleep 1
tap_on 'content-desc="Chat options"' || finish "FAIL Chat options not found in drawer"
sleep 1
tap_on 'content-desc="Chat mode: Chat"' || finish "FAIL back to the plain chat"
sleep 1
sleep 2

echo "Settings reach Ubuntu; Wi-Fi switch"
open_terminal || finish "FAIL Terminal button not found at the end"
sleep 4
type_line 'sh%st4.sh'
wait_for_end files/rootfs/root/result4.txt 60 || { run_as cat files/rootfs/root/result4.txt > "$OUT/result4.txt"; finish "FAIL settings test did not finish"; }
run_as cat files/rootfs/root/result4.txt > "$OUT/result4.txt"
adb shell dumpsys wifi | grep -m1 'Wi-Fi is' > "$OUT/wifi.txt"
adb shell svc wifi enable
grep -q '^key-set=yes' "$OUT/result4.txt" || finish "FAIL the API key did not reach Ubuntu"
grep -q '^wifi-off-exit=0' "$OUT/result4.txt" || finish "FAIL phone wifi off"
grep -q '^screen-off-exit=1' "$OUT/result4.txt" || finish "FAIL phone screen worked although screen control is off"
grep -q 'Screen control is off' "$OUT/result4.txt" || finish "FAIL phone screen did not say that screen control is off"
grep -q 'disabled' "$OUT/wifi.txt" || finish "FAIL Wi-Fi was not really switched off"

echo "Auto-switch: the chosen model does not exist, a backup must answer"
sleep 15 # Wi-Fi is coming back
adb shell am force-stop "$PKG"
adb shell "run-as $PKG sed -i 's#\\(name=.model.>\\)[^<]*#\\1opencode/no-such-model#' shared_prefs/termant.xml"
run_as cat shared_prefs/termant.xml > "$OUT/prefs2.xml"
grep -q 'no-such-model' "$OUT/prefs2.xml" || finish "FAIL could not prepare the auto-switch test"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 8
tap_on 'class="android.widget.EditText"' || finish "FAIL message box not found for auto-switch"
sleep 2
adb shell input text 'Say%shello%sin%sthree%swords'
sleep 1
tap_on 'content-desc="Send"'
wait_for_reply 80 || finish "FAIL auto-switch: no reply"
sleep 2
shot 17-auto-switch
adb logcat -d -s Termant:I > "$OUT/phone-log.txt"
grep -q "gave no answer, switching to" "$OUT/phone-log.txt" || finish "FAIL auto-switch did not happen"
grep -q 'Switched to' "$OUT/chat.json" || finish "FAIL auto-switch: the reply does not say it switched"
python3 - "$OUT/chat.json" <<'PY' || finish "FAIL auto-switch: the backup model did not answer"
import json, sys
last = json.load(open(sys.argv[1]))["messages"][-1]
print("auto-switch reply:", last)
sys.exit(1 if last["failed"] or not last["text"].strip() else 0)
PY

ask() { # <text with %s for spaces>
  tap_on 'class="android.widget.EditText"' || return 1
  sleep 2
  adb shell input text "$1"
  sleep 1
  tap_on 'content-desc="Send"' || return 1
  sleep 3
}

echo "Simulated busy model: a silent retry stops without unsafe replay"
# The local stand-in never reports a terminal session failure: a killed CLI
# alone cannot prove that its agent or a tool has stopped. The turn must fail
# closed instead of replaying on another model. The separate free-limit case
# below still verifies that completed tool work is not repeated.
change_prefs() { # <name=value, or name= to remove it> ...: stops the app and changes its settings
  sleep 2
  adb shell am force-stop "$PKG"
  run_as cat shared_prefs/termant.xml > "$OUT/prefs-now.xml"
  python3 - "$OUT/prefs-now.xml" "$@" <<'PY' || return 1
import re, sys
path = sys.argv[1]
x = open(path).read()
if "</map>" not in x:
    sys.exit(1)
for change in sys.argv[2:]:
    name, _, value = change.partition("=")
    n = re.escape(name)
    x = re.sub(r'[ \t]*<string name="%s">.*?</string>\n?' % n, "", x, flags=re.S)
    x = re.sub(r'[ \t]*<(long|int|boolean|float) name="%s"[^>]*/>\n?' % n, "", x)
    if value:
        x = x.replace("</map>", '    <string name="%s">%s</string>\n</map>' % (name, value))
open(path, "w").write(x)
PY
  adb shell "run-as $PKG sh -c 'cat > shared_prefs/termant.xml'" < "$OUT/prefs-now.xml"
}
# Unlike wait_for_reply, wait until the send button has actually returned: a
# streamed partial can otherwise look like a finished reply in chat.json.
wait_for_idle_reply() {
  for _ in $(seq 1 "$1"); do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
    if adb shell cat /sdcard/ui.xml 2>/dev/null | grep -q 'content-desc="Send"'; then
      run_as cat files/chat.json > "$OUT/chat.json" 2>/dev/null || true
      if python3 - "$OUT/chat.json" <<'PYIDLE'
import json, sys
try:
    messages = json.load(open(sys.argv[1]))['messages']
    m = messages[-1]
    sys.exit(0 if not m.get('user') and m.get('text', '').strip() else 1)
except Exception:
    sys.exit(1)
PYIDLE
      then return 0; fi
    fi
    sleep 2
  done
  return 1
}
limit_check() { # <calls expected, space separated> <python condition on the last message "m">
  run_as cat "$CACHE/ci-calls.txt" > "$OUT/limit-calls.txt"
  python3 - "$OUT/chat.json" "$OUT/limit-calls.txt" "$1" "$2" <<'PY'
import json, sys
m = json.load(open(sys.argv[1]))["messages"][-1]
calls = open(sys.argv[2]).read().split()
print("free limit: models asked:", calls)
print("free limit: reply:", m)
ok = calls == sys.argv[3].split() and eval(sys.argv[4])
sys.exit(0 if ok else 1)
PY
}
BIN=files/rootfs/root/.opencode/bin
CACHE=files/rootfs/root/.cache/termant
sleep 2
adb shell am force-stop "$PKG"
run_as cat shared_prefs/termant.xml > "$OUT/prefs-before-limit.xml"
grep -q '</map>' "$OUT/prefs-before-limit.xml" || finish "FAIL free limit: could not read the settings"
change_prefs model=opencode/big-pickle switched= switched_at= free_limit_until= backups=openrouter/recursive/flint-v1.1:free || finish "FAIL busy: could not prepare settings"
run_as mv "$BIN/opencode" "$BIN/opencode-real" || finish "FAIL busy: OpenCode is not where the test expects it"
adb shell "run-as $PKG sh -c 'cat > $BIN/opencode'" < android/ci/fake-limit.sh
run_as chmod 755 "$BIN/opencode"
run_as rm -f "$CACHE/ci-calls.txt" files/rootfs/root/limit-one files/rootfs/root/limit-two
run_as touch "$CACHE/ci-busy"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 8
start_new_chat || finish "FAIL busy: New chat button not found"
sleep 2
ask 'Reply%swith%sa%sgreeting' || finish "FAIL busy: could not send request"
wait_for_idle_reply 60 || { shot 17b-busy-timeout; finish "FAIL busy: silent retry did not end"; }
adb logcat -d -s Termant:I > "$OUT/phone-log.txt"
grep -q 'model retry timed out; stopping this attempt' "$OUT/phone-log.txt" || finish "FAIL busy: watchdog did not stop the stalled attempt"
limit_check "opencode/big-pickle" \
  'm["failed"] and "retry" in m["note"].lower() and "BUSY_BACKUP_OK" not in m["text"] and "Switched to" not in m["note"]' \
  || finish "FAIL busy: a timed-out uncertain session was replayed or did not report failure"
echo 'busy-retry=PASS (silent fake provider; uncertain session not replayed)'

# A prior tool action must not be repeated when the provider limit is reached.
echo "Free limit after a tool: preserve work and never replay it"
run_as rm -f "$CACHE/ci-busy" "$CACHE/ci-calls.txt"
change_prefs model=opencode/big-pickle switched= switched_at= free_limit_until= backups=openrouter/recursive/flint-v1.1:free || finish "FAIL free limit: could not prepare settings"
run_as touch "$CACHE/ci-limit" "$CACHE/ci-limit-first"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 8
start_new_chat || finish "FAIL free limit: New chat button not found"
sleep 2
ask 'First%srun%sthe%scommand:%stouch%s/root/limit-one%sThen%srun%sthe%scommand:%stouch%s/root/limit-two' || finish "FAIL free limit: could not send request"
wait_for_idle_reply 80 || { shot 17b-limit-timeout; finish "FAIL free limit: no reply"; }
adb logcat -d -s Termant:I > "$OUT/phone-log.txt"
grep -q "free limit: OpenCode refused 'opencode/big-pickle'" "$OUT/phone-log.txt" || finish "FAIL free limit: refusal not recognised"
limit_check "opencode/big-pickle" \
  'm["failed"] and "limit-one" in " ".join(m["steps"]) and "free usage is limited" in m["note"].lower()' \
  || finish "FAIL free limit: tool work was replayed or lost"
run_as test -e files/rootfs/root/limit-one || finish "FAIL free limit: first action not performed"
if run_as test -e files/rootfs/root/limit-two; then finish "FAIL free limit: second action unexpectedly performed"; fi

echo "Free limit known: next new message starts with the other free service"
change_prefs switched= switched_at= || finish "FAIL free limit: could not change settings"
grep -q 'name="free_limit_until"' "$OUT/prefs-now.xml" || finish "FAIL free limit: reset time not remembered"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 8
ask 'Reply%sonly%swith%sthe%sword%sAGAIN' || finish "FAIL free limit: could not send second message"
wait_for_idle_reply 60 || finish "FAIL free limit: no second reply"
limit_check "opencode/big-pickle openrouter/recursive/flint-v1.1:free" \
  'not m["failed"] and "AGAIN" in m["text"].upper()' \
  || finish "FAIL free limit: simulated free backup did not answer"

echo "Free limit without another service: one clear failure"
change_prefs model=opencode/big-pickle switched= switched_at= backups=opencode/big-pickle || finish "FAIL free limit: could not change settings"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 8
ask 'Reply%sonly%swith%sthe%sword%sLAST' || finish "FAIL free limit: could not send third message"
wait_for_idle_reply 60 || finish "FAIL free limit: no final reply"
limit_check "opencode/big-pickle openrouter/recursive/flint-v1.1:free opencode/big-pickle" \
  'm["failed"] and "free usage is limited" in m["text"].lower()' \
  || finish "FAIL free limit: missing clear failure"
cp "$OUT/chat.json" "$OUT/chat-limit-end.json"

# Back to the real OpenCode and the settings from before.
sleep 2
adb shell am force-stop "$PKG"
run_as rm -f "$CACHE/ci-limit" "$CACHE/ci-limit-first" "$CACHE/ci-busy"
run_as mv "$BIN/opencode-real" "$BIN/opencode" || finish "FAIL free limit: could not put OpenCode back"
adb shell "run-as $PKG sh -c 'cat > shared_prefs/termant.xml'" < "$OUT/prefs-before-limit.xml"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 8

echo "Chat history: an earlier chat can be reopened and continued"
start_new_chat || finish "FAIL New chat button not found"
sleep 2
ask 'Remember%sthis%sfruit:%smango.%sReply%sonly%sOK' || finish "FAIL could not send in a new chat"
shot 18-thinking
wait_for_idle_reply 80 || finish "FAIL history: no completed reply in chat one"
start_new_chat
sleep 2
shot 19-new-chat-with-recent
open_history || finish "FAIL history was not available after New chat"
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'Remember this fruit' /sdcard/ui.xml" || finish "FAIL the earlier chat is not in history after New chat"
adb shell input keyevent 4
sleep 1
ask 'Say%shi%sin%sone%sword' || finish "FAIL could not send in chat two"
wait_for_idle_reply 80 || finish "FAIL history: no completed reply in chat two"
open_history || finish "FAIL menu button not found for the history"
sleep 1
# The redesigned Menu button directly opens the history drawer.
sleep 2
shot 20-history
# the search finds the earlier chat by its own words, and the list comes back when it is cleared
tap_on 'content-desc="Search chats"' || finish "FAIL the search box is not in the history"
adb shell input text 'fruit'
sleep 2
shot 20b-history-search
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'Remember this fruit' /sdcard/ui.xml" || { shot 20c-history-search-fail; finish "FAIL the search did not find the earlier chat"; }
for _ in 1 2 3 4 5; do adb shell input keyevent 67; sleep 0.2; done
sleep 1
tap_on 'Remember this fruit' || finish "FAIL the earlier chat is not in the history list"
sleep 3
run_as cat files/chat.json > "$OUT/chat-reopened.json"
grep -q 'fruit: mango' "$OUT/chat-reopened.json" || finish "FAIL the earlier chat did not reopen"
ask 'Which%sfruit%sdid%sI%stell%syou%sin%sthis%sconversation?%sAnswer%swith%sthat%sfruit%sonly' || finish "FAIL could not send in the reopened chat"
wait_for_idle_reply 80 || finish "FAIL history: no completed reply in the reopened chat"
sleep 2
shot 21-reopened
adb logcat -d -s Termant:I | grep 'session:' > "$OUT/sessions.txt"
python3 - "$OUT/chat.json" "$OUT/chat-reopened.json" <<'PY' || finish "FAIL the reopened chat did not continue its previous session"
import json, sys
current = json.load(open(sys.argv[1]))
reopened = json.load(open(sys.argv[2]))
m = current["messages"]
print("reopened chat:", len(m), "messages; last:", m[-1]["text"])
# Verify session continuity and retained messages as well as the live model's
# response. The fruit is an ordinary test fact, not a password or secret.
ok = (bool(reopened.get("session")) and current.get("session") == reopened["session"]
      and len(m) == 4 and m[:2] == reopened["messages"] and not m[-1]["failed"]
      and "mango" in m[-1]["text"].lower())
sys.exit(0 if ok else 1)
PY

echo "Learning: notes and own tools are kept across chats"
NOTES=files/rootfs/root/.config/termant/learned/notes.txt
open_terminal || finish "FAIL learning: Terminal button not found"
sleep 4
type_line 'sh%st7.sh'
wait_for_end files/rootfs/root/result7.txt 24 || { run_as cat files/rootfs/root/result7.txt > "$OUT/result7.txt"; finish "FAIL learning: the test script did not finish"; }
run_as cat files/rootfs/root/result7.txt > "$OUT/result7.txt"
tap_on 'content-desc="Back to the chat"' || finish "FAIL learning: Chat button not found"
sleep 2
for want in note-exit=0 again-exit=0 papaya-notes=1 long-exit=1 forget-exit=0 forgotten=yes tool-exit=0 \
    tool-says=hello-from-tool-42 clash-exit=1 badname-exit=1 syntax-exit=1 bad-kept=no guide-note=1 guide-tool=1 \
    off-exit=1 off-guide=gone on-guide=there; do
  grep -q "^$want\$" "$OUT/result7.txt" || finish "FAIL learning: the learn command ($want expected)"
done
last_reply() { # <python condition on the last message "m">
  python3 - "$OUT/chat.json" "$1" <<'PY'
import json, sys
m = json.load(open(sys.argv[1]))["messages"][-1]
print("learning: reply:", {"text": m["text"][:200], "steps": m["steps"], "failed": m["failed"]})
sys.exit(0 if eval(sys.argv[2]) else 1)
PY
}
# A note saved before this chat began must be known in it.
start_new_chat || finish "FAIL learning: New chat button not found"
sleep 2
ask 'What%sis%smy%ssecret%sfruit?%sAnswer%swith%sone%sword' || finish "FAIL learning: could not ask about the note"
wait_for_reply 80 || finish "FAIL learning: no reply about the note"
run_as cat files/rootfs/root/.config/opencode/opencode.jsonc > "$OUT/opencode-learn.jsonc"
grep -q 'learned.md' "$OUT/opencode-learn.jsonc" || finish "FAIL learning: OpenCode is not told to read what was learned"
last_reply '"papaya" in m["text"].lower()' || finish "FAIL learning: a note from before was not known in a new chat"
# Told to remember something, the agent must save it by itself.
ask 'Remember%sfor%sall%sfuture%schats:%smy%sfavourite%scolour%sis%steal' || finish "FAIL learning: could not ask to remember"
wait_for_reply 80 || finish "FAIL learning: no reply to the request to remember"
sleep 2
shot 21b-learn-note
last_reply 'True'
run_as cat "$NOTES" > "$OUT/learn-notes.txt"
grep -qi 'teal' "$OUT/learn-notes.txt" || finish "FAIL learning: the agent did not save what it was told to remember"
# A tool saved before must be usable by name.
start_new_chat
sleep 2
ask 'Use%syour%sown%stool%sci-hello%sand%stell%sme%sexactly%swhat%sit%sprints' || finish "FAIL learning: could not ask for the tool"
wait_for_reply 80 || finish "FAIL learning: no reply about the tool"
last_reply '"hello-from-tool-42" in m["text"]' || finish "FAIL learning: the agent did not use its own tool"
# Making a tool by itself needs more from the model: reported, does not fail the test.
ask 'Make%syourself%sa%stool%snamed%sci-sum%sthat%sprints%sthe%ssum%sof%sthe%stwo%snumbers%sgiven%sto%sit.%sKeep%sit%sfor%slater' \
  && wait_for_reply 80
sleep 2
last_reply 'True'
if run_as head -n 3 files/rootfs/usr/local/bin/ci-sum 2>/dev/null | grep -q '^# termant-tool:'; then
  echo "the agent made the tool ci-sum by itself: yes" | tee "$OUT/learn.txt"
  run_as cat files/rootfs/usr/local/bin/ci-sum >> "$OUT/learn.txt"
else
  echo "the agent made the tool ci-sum by itself: NO" | tee "$OUT/learn.txt"
fi
run_as cat files/rootfs/root/.config/termant/learned.md > "$OUT/learned.md"
# Settings shows what was learned, and takes a note away.
run_as cat "$NOTES" > "$OUT/learn-notes.txt"
at=$(cut -f 2- "$OUT/learn-notes.txt" | grep -n papaya | head -n 1 | cut -d: -f1)
[ -n "$at" ] || finish "FAIL learning: the first note is gone"
open_history || finish "FAIL menu button not found for learning"
sleep 1
tap_on 'content-desc="Settings"' || finish "FAIL learning: Settings button not found"
sleep 1
tap_on 'content-desc="Phone"' || finish "FAIL the Settings Phone page did not open"
sleep 2
open_section 'WHAT THE AGENT HAS LEARNED' || finish "FAIL learning: section did not expand"
found=
for _ in $(seq 1 45); do
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  if adb shell "grep -q 'content-desc=.Remove note $at.' /sdcard/ui.xml"; then found=1; break; fi
  adb shell input swipe 160 500 160 200 300; sleep 1
done
[ -n "$found" ] || { shot 21c-learn-settings; finish "FAIL learning: Settings does not show the notes"; }
adb shell input swipe 160 400 160 300 300; sleep 1 # away from the screen's edge
shot 21c-learn-settings
adb shell "grep -q 'Remove tool ci-hello' /sdcard/ui.xml" || { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell "grep -q 'Remove tool ci-hello' /sdcard/ui.xml"; } \
  || echo "learning: the tool is further down in Settings than this screen"
tap_on "content-desc=\"Remove note $at\"" || finish "FAIL learning: the remove button of a note was not found"
sleep 2
run_as cat "$NOTES" > "$OUT/learn-notes-after.txt"
grep -q papaya "$OUT/learn-notes-after.txt" && finish "FAIL learning: Settings did not remove the note"
grep -qi teal "$OUT/learn-notes-after.txt" || finish "FAIL learning: Settings removed the wrong note"
leave_phone_settings || finish "FAIL learning: Back arrow not found in Settings"
sleep 2

echo "Looking after the user: the agent writes first, nobody asked"
care_log() { adb logcat -d -s Termant:I | grep 'care:' > "$OUT/care-log.txt"; }
care_wait() { # <text in the app's log> <how many such lines> <tries of 3 s>
  for _ in $(seq 1 "$3"); do
    [ "$(adb logcat -d -s Termant:I | grep -c "$1")" -ge "$2" ] && return 0
    sleep 3
  done
  return 1
}
open_terminal || finish "FAIL care: Terminal button not found"
sleep 4
type_line 'sh%st8.sh'
wait_for_end files/rootfs/root/result8.txt 24 || { run_as cat files/rootfs/root/result8.txt > "$OUT/result8.txt"; finish "FAIL care: the test script did not finish"; }
run_as cat files/rootfs/root/result8.txt > "$OUT/result8.txt"
for want in off-exit=1 off-now-exit=1 badtime-exit=1 manytimes-exit=1 times-exit=0 on-exit=0 times-kept=1 plan-exit=0 \
    twice-exit=1 listed=1 cancel-exit=0 cancel-again-exit=1 left=0 zero-exit=1 notopic-exit=1 badwhen-exit=1 \
    at-exit=0 at-cancel-exit=0 soon-exit=0; do
  grep -q "^$want\$" "$OUT/result8.txt" || finish "FAIL care: the phone care command ($want expected)"
done
tap_on 'content-desc="Back to the chat"' || finish "FAIL care: Chat button not found"
sleep 2
start_new_chat || finish "FAIL care: New chat button not found"
sleep 2
# The old floating card was deliberately removed. A background check-in must
# still reach the user through its notification and be saved in the chat below.
adb shell input keyevent 3
if ! care_wait 'care: asked:' 1 130; then
  care_log; cat "$OUT/care-log.txt"; shot 21d-care-nothing
  finish "FAIL care: the agent did not write at the moment it had planned"
fi
sleep 3
shot 21c-care-background
care_log; cat "$OUT/care-log.txt"
grep -q 'care: check-in started about: which colour' "$OUT/care-log.txt" || finish "FAIL care: the check-in was not about what was planned"
grep -q 'care: shown as a notification' "$OUT/care-log.txt" || finish "FAIL care: no notification while Termant was not on screen"
adb shell dumpsys notification --noredact > "$OUT/care-notification.txt" 2>&1
grep -qE "channel=care|mChannelId=care|mId='care'" "$OUT/care-notification.txt" \
  || finish "FAIL care: Android does not show the check-in's notification"
adb shell cmd statusbar expand-notifications; sleep 3
shot 21d-care-notification
adb shell cmd statusbar collapse; sleep 2
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 4
shot 21e-care-chat
run_as cat files/chat.json > "$OUT/chat.json"
cp "$OUT/chat.json" "$OUT/chat-care.json"
python3 - "$OUT/chat.json" <<'PY' || finish "FAIL care: the agent's own message is not in the chat as it should be"
import json, sys
ms = json.load(open(sys.argv[1]))["messages"]
print("care: chat:", [{"user": m["user"], "first": m.get("first"), "text": m["text"][:240], "steps": m["steps"]} for m in ms])
m = ms[-1]
ok = len(ms) == 1 and not m["user"] and m.get("first") and not m["failed"] and m["text"].strip() and "this time you speak first" not in m["text"]
print("care: mentions the colour it has a note on:", "yes" if "teal" in m["text"].lower() else "NO")
print("care: ends with a question:", "yes" if "?" in m["text"] else "NO")
sys.exit(0 if ok else 1)
PY
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'Termant asked by itself' /sdcard/ui.xml" || finish "FAIL care: the chat does not mark the message as the agent's own"
run_as cat files/care.json > "$OUT/care-after.json"
grep -q 'which colour' "$OUT/care-after.json" && finish "FAIL care: the planned moment is still planned after it came"
# The user answers in the chat, and mentions something a friend would ask about later (reported, does not fail the test).
ask 'It%sis%steal,%syes.%sTomorrow%sat%s10%sin%sthe%smorning%sI%shave%smy%sdriving%stest' && wait_for_reply 80
sleep 2
shot 21f-care-answer
last_reply 'True'
if ! last_reply 'not m["failed"]' >/dev/null && run_as cat shared_prefs/termant.xml | grep -q 'name="free_limit_until"'; then
  # OpenCode refused the answer to a check-in with its free limit. Find out whether it refuses everything now
  # (this runner's share is used up) or only the conversation that the agent began.
  open_terminal && sleep 4 && type_line 'sh%st9.sh' && wait_for_end files/rootfs/root/result9.txt 40
  run_as cat files/rootfs/root/result9.txt > "$OUT/result9.txt"
  tail -n 12 "$OUT/result9.txt"
  if grep -q '^fresh-exit=0' "$OUT/result9.txt"; then
    finish "FAIL care: OpenCode refused the answer to a check-in with its free limit, but answers a new conversation"
  fi
  finish "FAIL care: OpenCode's real free limit was reached on this runner, no model answers any more (run it again later)"
fi
run_as cat files/care.json > "$OUT/care-planned.json"
if grep -q '"topic"' "$OUT/care-planned.json"; then
  echo "the agent planned by itself to come back to the driving test: yes" | tee "$OUT/care.txt"
else
  echo "the agent planned by itself to come back to the driving test: NO" | tee "$OUT/care.txt"
fi
cat "$OUT/care-planned.json" >> "$OUT/care.txt"; echo >> "$OUT/care.txt"
# Settings: "Ask me now" starts a check-in, and the switch turns all of it off.
care_row() { # <text of the row>: scrolls Settings until it shows
  for _ in $(seq 1 45); do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    top=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep "text=\"$1\"" | head -1 \
      | grep -o 'bounds="[^"]*"' | grep -o '[0-9]*' | sed -n 2p)
    if [ -n "$top" ]; then
      # low on the screen: bring it away from the edge (higher up, the same swipe would push it out of sight)
      if [ "$top" -gt 380 ]; then adb shell input swipe 160 400 160 300 300; sleep 1; fi
      return 0
    fi
    adb shell input swipe 160 500 160 200 300; sleep 1
  done
  return 1
}
start_new_chat
sleep 2
open_history || finish "FAIL menu button not found for care"
sleep 1
tap_on 'content-desc="Settings"' || finish "FAIL care: Settings button not found"
sleep 1
tap_on 'content-desc="Phone"' || finish "FAIL the Settings Phone page did not open"
sleep 2
open_section 'LOOKING AFTER YOU' || finish "FAIL care: section did not expand"
care_row 'Ask me now' || { shot 21g-care-settings; finish "FAIL care: Settings does not show the check-ins"; }
shot 21g-care-settings
asked=$(adb logcat -d -s Termant:I | grep -c 'care: asked:')
tap_on 'text="Ask me now"' || finish "FAIL care: the Ask me now row was not found"
sleep 2
leave_phone_settings || finish "FAIL care: Back arrow not found in Settings"
sleep 2
shot 21h-care-writing
if ! care_wait 'care: asked:' $((asked + 1)) 60; then
  care_log; cat "$OUT/care-log.txt"
  # not a fault of the app: OpenCode counts free use per network, and this runner's share can be used up
  run_as cat shared_prefs/termant.xml | grep -q 'name="free_limit_until"' \
    && finish "FAIL care: OpenCode's real free limit was reached on this runner, no model answers any more (run it again later)"
  finish "FAIL care: Ask me now brought no message"
fi
sleep 2
shot 21i-care-now
run_as cat files/chat.json > "$OUT/chat.json"
last_reply 'not m["user"] and m.get("first") and not m["failed"] and m["text"].strip()' || finish "FAIL care: the message after Ask me now is not right"
# The conversation the agent began must go on like any other when the user answers.
ask 'I%sam%sfine,%sthank%syou.%sAnswer%sin%sone%sshort%ssentence' || finish "FAIL care: could not answer the check-in"
wait_for_reply 80 || finish "FAIL care: no reply to the answer to a check-in"
sleep 2
shot 21i2-care-answered
last_reply 'not m["failed"] and m["text"].strip()' || finish "FAIL care: the answer to a check-in got no proper reply"
open_history || finish "FAIL menu button not found for care, the second time"
sleep 1
tap_on 'content-desc="Settings"' || finish "FAIL care: Settings button not found the second time"
sleep 1
tap_on 'content-desc="Phone"' || finish "FAIL the Settings Phone page did not open"
sleep 2
open_section 'LOOKING AFTER YOU' || finish "FAIL care: section did not expand the second time"
care_row 'Ask me by itself' || finish "FAIL care: the switch is not in Settings"
tap_on 'text="Ask me by itself"' || finish "FAIL care: the switch was not found"
sleep 2
shot 21j-care-off
run_as cat shared_prefs/termant.xml > "$OUT/prefs-care.xml"
grep -q 'name="care_on" value="false"' "$OUT/prefs-care.xml" || finish "FAIL care: the switch in Settings did not turn the check-ins off"
adb shell dumpsys alarm > "$OUT/dumpsys-alarm-care.txt" 2>&1
grep -q 'termant://care' "$OUT/dumpsys-alarm-care.txt" && echo "care: alarms are still set after turning off" | tee -a "$OUT/care.txt"
care_log
leave_phone_settings || finish "FAIL care: Back arrow not found in Settings the second time"
sleep 2

echo "Streaming: the words of a reply show up while it is being written"
start_new_chat
sleep 2
ask 'Write%sa%sstory%sof%sabout%s150%swords%sabout%sa%skite.%sDo%snot%srun%sany%scommand' || finish "FAIL could not send the streaming request"
for i in 1 2 3 4 5 6 7 8; do sleep 2; shot "22-stream-$i"; done
wait_for_reply 80 || finish "FAIL streaming: no reply"
sleep 2
shot 23-stream-done
adb logcat -d -s Termant:I | grep 'stream:' > "$OUT/stream.txt"
cat "$OUT/stream.txt"
# the reply's words went into this chat's own feed file, not a shared one
feedid=$(run_as cat files/chat.json 2>/dev/null | python3 -c 'import json,sys; print(json.load(sys.stdin)["id"])' 2>/dev/null)
[ -n "$feedid" ] || finish "FAIL streaming: could not read the chat id"
feed=files/rootfs/root/.cache/termant/events-$feedid.txt
run_as cat "$feed.log" 2>&1 | tail -n 60 > "$OUT/stream-server-log.txt"
run_as cat "$feed" 2>/dev/null | grep -o '"type":"[^"]*"' | sort | uniq -c > "$OUT/stream-event-types.txt"
run_as cat "$feed" 2>/dev/null | grep -m 3 'session.text.delta' | cut -c 1-600 > "$OUT/stream-sample.txt"
cat "$OUT/stream-event-types.txt"
grep -q 'stream: [1-9][0-9]* pieces' "$OUT/stream.txt" || finish "FAIL streaming: no reply arrived piece by piece"

echo "Helper agents in the chat: the main agent hands two parts of a job to helpers"
# OpenCode is the real one. The model is a pretend one on the test machine (fake_model.py),
# so that the result does not hang on whether a real model chooses to use helpers.
rm -f "$OUT/fake-model-port" "$OUT/helpers-model-asked.txt"
python3 android/ci/fake_model.py "$OUT/fake-model-port" "$OUT/helpers-model-asked.txt" 'touch /root/helper-ran.txt' 0.0.0.0 > "$OUT/fake-model.log" 2>&1 < /dev/null &
fake_model=$!
for _ in $(seq 1 50); do [ -s "$OUT/fake-model-port" ] && break; sleep 0.2; done
[ -s "$OUT/fake-model-port" ] || finish "FAIL helpers: the pretend model did not start"
# a pretend picture service too, for `draw` in the chat (further down)
rm -f "$OUT/fake-draw-port" "$OUT/draw-asked.txt"
python3 android/ci/fake_draw.py "$OUT/fake-draw-port" "$OUT/draw-asked.txt" 0.0.0.0 > "$OUT/fake-draw.log" 2>&1 < /dev/null &
fake_draw=$!
for _ in $(seq 1 50); do [ -s "$OUT/fake-draw-port" ] && break; sleep 0.2; done
[ -s "$OUT/fake-draw-port" ] || finish "FAIL picture: the pretend picture service did not start"
# and a pretend APILayer, for `apilayer` in the chat (further down)
rm -f "$OUT/fake-apilayer-port" "$OUT/apilayer-asked.txt"
python3 android/ci/fake_apilayer.py "$OUT/fake-apilayer-port" "$OUT/apilayer-asked.txt" 0.0.0.0 > "$OUT/fake-apilayer.log" 2>&1 < /dev/null &
fake_apilayer=$!
for _ in $(seq 1 50); do [ -s "$OUT/fake-apilayer-port" ] && break; sleep 0.2; done
[ -s "$OUT/fake-apilayer-port" ] || finish "FAIL apilayer: the pretend APILayer did not start"
KEYS=files/rootfs/root/.config/termant/keys.env
keys_before=$(mktemp)
sleep 2
adb shell am force-stop "$PKG"
run_as cat shared_prefs/termant.xml > "$OUT/prefs-before-helpers.xml"
grep -q '</map>' "$OUT/prefs-before-helpers.xml" || finish "FAIL helpers: could not read the settings"
had_keys=; run_as test -f "$KEYS" && had_keys=1 && run_as cat "$KEYS" > "$keys_before"
# the keys file is read before every chat message: it points OpenCode at the pretend model (10.0.2.2 is the test machine)
{
  cat "$keys_before"
  echo "export OPENCODE_CONFIG_CONTENT='{\"provider\":{\"termanttest\":{\"npm\":\"@ai-sdk/openai-compatible\",\"name\":\"Termant test\",\"options\":{\"baseURL\":\"http://10.0.2.2:$(cat "$OUT/fake-model-port")/v1\",\"apiKey\":\"x\"},\"models\":{\"fake\":{\"name\":\"Fake\"}}}}}'"
  # and `draw` at the pretend picture services: the user's own (pretend) Puter
  # account first, then the keyless services
  echo "export TERMANT_DRAW_PUTER=http://10.0.2.2:$(cat "$OUT/fake-draw-port")/puterok TERMANT_DRAW_POLLINATIONS=http://10.0.2.2:$(cat "$OUT/fake-draw-port")/png TERMANT_DRAW_HORDE=http://10.0.2.2:$(cat "$OUT/fake-draw-port")/horde TERMANT_DRAW_GAP=0 TERMANT_DRAW_POLL=0.2"
  # and `apilayer` at the pretend APILayer
  echo "export TERMANT_APILAYER=http://10.0.2.2:$(cat "$OUT/fake-apilayer-port")/gw TERMANT_APILAYER_MARKET=http://10.0.2.2:$(cat "$OUT/fake-apilayer-port")"
} | adb shell "run-as $PKG sh -c 'mkdir -p files/rootfs/root/.config/termant && cat > $KEYS'"
# the token of the pretend Puter account, as "draw puter add" would save it
adb shell "run-as $PKG sh -c 'umask 077 && echo ci-puter-token > files/rootfs/root/.config/termant/puter.token'"
change_prefs model=termanttest/fake fast=on switched= switched_at= free_limit_until= || finish "FAIL helpers: could not prepare the settings"
run_as rm -f files/rootfs/root/helper-ran.txt
# a helper of the user's own, as "team add poet ..." writes it
adb shell "run-as $PKG sh -c 'mkdir -p files/rootfs/root/.config/opencode/agents && cat > files/rootfs/root/.config/opencode/agents/poet.md'" <<'POET'
---
description: "Writes one short line of verse on a given subject."
mode: subagent
---
POET-MARK You write one short line of verse about the subject you are given.

Do not touch the screen. Do not ask the user anything. Your last message is your report to the main agent.
POET
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 8
# A synthetic model first claims to act without any tool call. The app must
# not present that as success. No Instagram app or real account is involved.
start_new_chat || finish "FAIL phone routing: New chat button not found"
sleep 2
ask 'Instagram%skholkar%s10%svideo%slagakar%sFIR%sWapas%sYahan%sa%sjao' || finish "FAIL phone routing: could not send task"
wait_for_reply 100 || finish "FAIL phone routing: no reply to synthetic task"
cp "$OUT/chat.json" "$OUT/chat-phone-fiction.json"
python3 - "$OUT/chat-phone-fiction.json" <<'PY' || finish "FAIL phone routing: a fictional action appeared successful"
import json, sys
m = json.load(open(sys.argv[1]))['messages'][-1]
print('synthetic phone action:', m)
sys.exit(0 if m['failed'] and 'Executing:' not in m['text'] and m['text'].strip() else 1)
PY
# A second deterministic model response chooses the real, read-only phone
# battery command; it proves that this ordinary Hinglish request can reach the
# real agent and bridge, not that any real model will always choose correctly.
start_new_chat || finish "FAIL phone routing: second chat not found"
sleep 2
ask 'phone%sbattery%sdikhao' || finish "FAIL phone routing: could not send battery request"
wait_for_reply 100 || finish "FAIL phone routing: no battery reply"
cp "$OUT/chat.json" "$OUT/chat-phone-attempt.json"
python3 - "$OUT/chat-phone-attempt.json" <<'PY' || finish "FAIL phone routing: phone tool attempt not shown"
import json, sys
m = json.load(open(sys.argv[1]))['messages'][-1]
print('synthetic provider phone attempt:', m)
sys.exit(0 if not m['failed'] and any('phone battery' in s for s in m.get('steps', [])) else 1)
PY

start_new_chat || finish "FAIL helpers: New chat button not found"
sleep 2
ask 'TEAM%splease' || finish "FAIL helpers: could not send the request"
for i in 1 2 3; do sleep 2; shot "23b-helpers-$i"; done
wait_for_reply 100 || { shot 23c-helpers-timeout; adb logcat -d -s Termant:I | tail -30; cat "$OUT/helpers-model-asked.txt"; finish "FAIL helpers: no reply"; }
sleep 2
shot 23d-helpers-done
cp "$OUT/chat.json" "$OUT/chat-helpers.json"
# the newest "activity:" line is that of this reply
adb logcat -d -s Termant:I | grep 'activity:' | tail -n 1 > "$OUT/helpers-activity.txt"
cat "$OUT/helpers-activity.txt" "$OUT/helpers-model-asked.txt"
python3 - "$OUT/chat-helpers.json" <<'PY' || finish "FAIL helpers: the chat does not show the two helpers and what they reported"
import json, sys
m = json.load(open(sys.argv[1]))["messages"][-1]
print("helpers: reply:", m)
ok = (not m["failed"] and "RESEARCH REPORT: chai is tea." in m["text"] and "POEM REPORT: garam chai" in m["text"]
      and "Helper researcher: Find out about chai" in m["steps"] and "Helper poet: A poem about chai" in m["steps"]
      and not any(s.startswith("Helper: ") for s in m["steps"]))
sys.exit(0 if ok else 1)
PY
run_as test -f files/rootfs/root/helper-ran.txt || finish "FAIL helpers: the helper did not run its command"
grep -q 'activity: .*helper' "$OUT/helpers-activity.txt" || finish "FAIL helpers: the app did not notice that helper agents were working"

echo "Team mode: three teammates at once, then the summary"
start_new_chat || finish "FAIL team mode: New chat button not found"
sleep 2
ask 'TEAMMODE%sis%schai%sgood' || finish "FAIL team mode: could not send the request"
wait_for_reply 120 || { shot 24-team-timeout; tail -n 10 "$OUT/helpers-model-asked.txt"; finish "FAIL team mode: no reply"; }
shot 24-team-done
cp "$OUT/chat.json" "$OUT/chat-team.json"
python3 - "$OUT/chat-team.json" <<'PY' || finish "FAIL team mode: the chat does not show the three teammates and the summary"
import json, sys
m = json.load(open(sys.argv[1]))["messages"][-1]
print("team mode: reply:", m)
ok = (not m["failed"]
      and "FRIDAY REPORT" in m["text"] and "ULTRON REPORT" in m["text"] and "JARVIS REPORT" in m["text"]
      and "Helper friday: The careful one" in m["steps"] and "Helper ultron: The different one" in m["steps"]
      and "Helper jarvis: The quick one" in m["steps"]
      and not any(s.startswith("Helper: ") for s in m["steps"]))
sys.exit(0 if ok else 1)
PY

echo "A picture from words in the chat: the agent runs draw, the picture shows under the reply, the gallery has a copy"
# The model is the pretend one (asked "RUN command" it runs that command); `draw`, the app and the
# phone's gallery are the real ones. The picture comes from the pretend picture service.
start_new_chat || finish "FAIL picture: New chat button not found"
sleep 2
ask 'RUN%sdraw%s--wide%ssunrise%sover%sgreen%shills' || finish "FAIL picture: could not send the request"
wait_for_reply 60 || { shot 23e-picture-timeout; adb logcat -d -s Termant:I | tail -30; finish "FAIL picture: no reply"; }
sleep 3
shot 23e-picture
cp "$OUT/chat.json" "$OUT/chat-picture.json"
# what the run named itself, and what `draw` listed where: the two must agree for the reply to carry the picture
{
  echo "== files/rootfs/root/.cache/termant"
  run_as ls -la files/rootfs/root/.cache/termant
  echo "== turn file:"
  adb shell "run-as $PKG cat files/rootfs/root/.cache/termant/turn" 2>&1
  echo "== drawn lists:"
  adb shell "run-as $PKG sh -c 'for f in files/rootfs/root/.cache/termant/drawn-*.txt; do echo -- \$f; cat \$f; done'" 2>&1 || true
  echo "== any drawn list or turn file anywhere in Ubuntu:"
  adb shell "run-as $PKG sh -c 'find files/rootfs/root -name drawn-*.txt -o -path *cache/termant/turn 2>/dev/null | while read -r f; do echo -- \$f; cat \$f 2>/dev/null; done'" 2>&1 || true
} > "$OUT/picture-cache.txt" 2>&1
cat "$OUT/draw-asked.txt"
python3 - "$OUT/chat-picture.json" "$OUT/picture-path.txt" <<'PY' || finish "FAIL picture: the reply does not carry the picture that was drawn"
import json, sys
m = json.load(open(sys.argv[1]))["messages"][-1]
print("picture: reply:", m)
pictures = m.get("pictures") or []
ok = (not m["failed"] and len(pictures) == 1 and "drawn by Puter" in m["text"]
      and "A copy is in the phone's gallery: Pictures/Termant/sunrise-over-green-hills-" in m["text"])
if ok:
    path, _, address = pictures[0].partition("\t")
    print("picture: file", path, "address", address)
    ok = (path.startswith("/root/pictures/sunrise-over-green-hills-") and path.endswith(".png")
          and address.startswith("content://media/"))
    open(sys.argv[2], "w").write(path)
sys.exit(0 if ok else 1)
PY
run_as test -s "files/rootfs$(cat "$OUT/picture-path.txt")" || finish "FAIL picture: the picture's file is not in Ubuntu"
grep -q '^POST /puterok/drivers/call .*"prompt": "sunrise over green hills".*"ratio": {"w": 1536, "h": 1024}' "$OUT/draw-asked.txt" || finish "FAIL picture: Puter was not asked for a wide picture of these words"
grep -q '^POST /puterok/drivers/call .*"auth_token": "ci-puter-token"' "$OUT/draw-asked.txt" || finish "FAIL picture: the saved Puter token was not sent"
adb shell content query --uri content://media/external/images/media --projection _display_name:relative_path:mime_type:_size > "$OUT/gallery.txt" 2>&1
cat "$OUT/gallery.txt"
grep -q "_display_name=$(basename "$(cat "$OUT/picture-path.txt")"), relative_path=Pictures/Termant/, mime_type=image/png" "$OUT/gallery.txt" || finish "FAIL picture: the phone's gallery has no copy in Pictures/Termant"
adb logcat -d -s Termant:I | grep -q 'chat: pictures drawn: 1' || finish "FAIL picture: the app did not take the picture into the reply"
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'content-desc=\"Picture: sunrise-over-green-hills-' /sdcard/ui.xml" || finish "FAIL picture: the chat does not show the picture"
tap_on 'content-desc="Picture: sunrise-over-green-hills-' || finish "FAIL picture: the picture cannot be tapped"
sleep 3
shot 23f-picture-open
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'text=\"Open in gallery\"' /sdcard/ui.xml" || finish "FAIL picture: opened large, it does not offer the gallery"
adb shell "grep -q 'text=\"Share\"' /sdcard/ui.xml" || finish "FAIL picture: opened large, it does not offer to share"
tap_on 'text="Close"' || adb shell input keyevent 4
sleep 2
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'content-desc=\"Send\"' /sdcard/ui.xml" || finish "FAIL picture: the chat did not come back after the large picture"
# the picture is still under the reply when the app is opened again (it is kept with the chat)
# the picture is still under the reply when the app is opened again (it is kept with the
# chat). The phone may take a breath to bring the chat back, so the asking goes a few
# times; if the picture is still gone, the chat's own story comes with the failure.
adb shell am force-stop "$PKG"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
pic_kept=0
for i in 1 2 3 4; do
    sleep 7
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    if adb shell "grep -q 'content-desc=\"Picture: sunrise-over-green-hills-' /sdcard/ui.xml"; then pic_kept=1; break; fi
done
shot 23g-picture-kept
[ "$pic_kept" = "1" ] \
    || { run_as cat files/chat.json > "$OUT/chat-reopened.json" 2>/dev/null; adb logcat -d -s Termant:I | tail -40 > "$OUT/chat-reopened-logcat.txt" 2>/dev/null; finish "FAIL picture: after the app was opened again the chat has lost the picture"; }

echo "A command that runs for a while: the chat shows the newest line it has printed (how far a download is)"
# The model is the pretend one; OpenCode, its event feed and the app are the real ones. The command
# prints a line every 2 s, the way a download says how far it is.
printf '%s\n' 'for i in 1 2 3 4 5 6; do echo "got $i of 6 MB"; sleep 2; done' > "$OUT/slow.sh"
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/slow.sh'" < "$OUT/slow.sh"
start_new_chat || finish "FAIL progress: New chat button not found"
sleep 2
ask 'RUN%sbash%s/root/slow.sh' || finish "FAIL progress: could not send the request"
sleep 4
shot 23d-progress
wait_for_reply 40 || { shot 23d-progress-timeout; adb logcat -d -s Termant:I | tail -30; finish "FAIL progress: no reply"; }
cp "$OUT/chat.json" "$OUT/chat-progress.json"
python3 - "$OUT/chat-progress.json" <<'PY' || finish "FAIL progress: the command did not run to its end in the chat"
import json, sys
m = json.load(open(sys.argv[1]))["messages"][-1]
print("progress: reply:", m)
sys.exit(0 if not m["failed"] and "got 6 of 6 MB" in m["text"] and any("slow.sh" in step for step in m.get("steps", [])) else 1)
PY
adb logcat -d -s Termant:I | grep 'progress:' | tail -n 1 > "$OUT/progress.txt"
cat "$OUT/progress.txt"
# at least three of the six lines must have been seen while the command was still running
grep -q 'progress: \([3-9]\|[1-9][0-9]\) lines of running commands shown' "$OUT/progress.txt" || finish "FAIL progress: the app did not follow what the running command printed"

echo "Two chats at a time: the task in one goes on running while the other answers"
# The model is the pretend one; the two chats, their own event feeds and the app are real.
# Chat A gets a command that runs for 45 s; the user starts chat B while it runs and asks its
# own (a few seconds). Each chat must answer with the output of its own command, no words of
# the other's, and A must still be running when B has answered.
printf '%s\n' 'sleep 45; echo PARALLEL-A-DONE' > "$OUT/parallel-a.sh"
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/parallel-a.sh'" < "$OUT/parallel-a.sh"
printf '%s\n' 'sleep 2; echo PARALLEL-B-DONE' > "$OUT/parallel-b.sh"
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/parallel-b.sh'" < "$OUT/parallel-b.sh"
start_new_chat || finish "FAIL parallel: New chat button not found"
sleep 2
ask 'RUN%sbash%s/root/parallel-a.sh' || finish "FAIL parallel: could not send to chat A"
sleep 6 # the model has asked for the command and OpenCode is running it now
run_as cat files/chat.json > "$OUT/chat-a.json" 2>/dev/null
a_id=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["id"])' "$OUT/chat-a.json" 2>/dev/null)
[ -n "$a_id" ] || finish "FAIL parallel: could not read the id of chat A"
start_new_chat || finish "FAIL parallel: New chat button not found (the second)"
sleep 3
# the task that runs behind the screen is shown above the messages
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'Running behind this chat' /sdcard/ui.xml" || { shot 24a-parallel-no-chip; adb logcat -d -s Termant:I | tail -30; finish "FAIL parallel: the task running behind the chat is not shown"; }
shot 24a-parallel-chip
ask 'RUN%sbash%s/root/parallel-b.sh' || finish "FAIL parallel: could not send to chat B"
wait_for_reply 80 || { shot 24b-parallel-b-timeout; adb logcat -d -s Termant:I | tail -30; finish "FAIL parallel: no reply in chat B while A runs"; }
# B has answered; A must still be running (its command takes 45 s, B a moment)
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'Running behind this chat' /sdcard/ui.xml" || { shot 24b-parallel-a-finished-early; finish "FAIL parallel: chat A was not still running when B answered"; }
shot 24b-parallel-both-running
run_as cat files/chat.json > "$OUT/chat-b.json" 2>/dev/null
b_id=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["id"])' "$OUT/chat-b.json" 2>/dev/null)
[ -n "$b_id" ] && [ "$b_id" != "$a_id" ] || finish "FAIL parallel: chat B is not a different chat from A"
# the parked chat finishes behind the screen: it is saved to its own file, and told of
a_file="files/chats/$a_id.json"
for _ in $(seq 1 40); do
  run_as cat "$a_file" 2>/dev/null | grep -q 'PARALLEL-A-DONE' && break
  sleep 3
done
run_as cat "$a_file" > "$OUT/chat-a-done.json" 2>/dev/null
python3 - "$OUT/chat-a-done.json" "$OUT/chat-b.json" <<'PY' || { shot 24c-parallel-mixed; adb logcat -d -s Termant:I | tail -40; finish "FAIL parallel: the two chats mixed each other's words"; }
import json, sys
a = json.load(open(sys.argv[1]))["messages"][-1]
b = json.load(open(sys.argv[2]))["messages"][-1]
print("A replied:", a["text"][:120])
print("B replied:", b["text"][:120])
ok = (not a["failed"] and not b["failed"]
      and "PARALLEL-A-DONE" in a["text"] and "PARALLEL-B-DONE" not in a["text"]
      and "PARALLEL-B-DONE" in b["text"] and "PARALLEL-A-DONE" not in b["text"])
sys.exit(0 if ok else 1)
PY
shot 24c-parallel-both-done
# the chat on screen comes back to where the test begins: a fresh chat
start_new_chat || finish "FAIL parallel: New chat button not found (the third)"
sleep 2

echo "APILayer in the chat: the key typed as a message is saved without a model, then the agent calls an API with it"
# `apilayer`, the app and the chat are the real ones; APILayer is the pretend one, the model too.
start_new_chat || finish "FAIL apilayer: New chat button not found"
sleep 2
run_as rm -f files/rootfs/root/.config/termant/apilayer.json
asked_before=$(wc -l < "$OUT/helpers-model-asked.txt")
ask 'apilayer%skey%sgoodkey0123456789goodkey01234567' || finish "FAIL apilayer: could not send the key"
wait_for_reply 40 || { shot 23h-apilayer-key-timeout; adb logcat -d -s Termant:I | tail -30; finish "FAIL apilayer: no reply to the key"; }
sleep 2
shot 23h-apilayer-key
cp "$OUT/chat.json" "$OUT/chat-apilayer-key.json"
python3 - "$OUT/chat-apilayer-key.json" <<'PY' || finish "FAIL apilayer: the key typed as a message was not saved by the app itself"
import json, sys
m = json.load(open(sys.argv[1]))["messages"][-1]
print("apilayer: reply to the key:", m)
sys.exit(0 if not m["failed"] and "Saved the key good...67 (32 letters)" in m["text"] and "goodkey0123456789goodkey01234567" not in m["text"] else 1)
PY
[ "$(wc -l < "$OUT/helpers-model-asked.txt")" = "$asked_before" ] || { tail -n 5 "$OUT/helpers-model-asked.txt"; finish "FAIL apilayer: the message with the key went to a model"; }
run_as cat files/rootfs/root/.config/termant/apilayer.json > "$OUT/apilayer-saved.json" 2>/dev/null
grep -q '"key": "goodkey0123456789goodkey01234567"' "$OUT/apilayer-saved.json" || finish "FAIL apilayer: the key is not saved in Ubuntu"
ask 'RUN%sapilayer%sget%sexchangerates_data/latest%sbase=USD%ssymbols=INR' || finish "FAIL apilayer: could not send the request"
wait_for_reply 60 || { shot 23i-apilayer-timeout; adb logcat -d -s Termant:I | tail -30; finish "FAIL apilayer: no reply"; }
sleep 2
shot 23i-apilayer-answer
cp "$OUT/chat.json" "$OUT/chat-apilayer.json"
cat "$OUT/apilayer-asked.txt"
python3 - "$OUT/chat-apilayer.json" <<'PY' || finish "FAIL apilayer: the reply does not carry what the API answered"
import json, sys
m = json.load(open(sys.argv[1]))["messages"][-1]
print("apilayer: reply:", m)
sys.exit(0 if not m["failed"] and "83.512345" in m["text"] else 1)
PY
grep -q '^GET /gw/exchangerates_data/latest?base=USD&symbols=INR key=goodkey0123456789goodkey01234567 ' "$OUT/apilayer-asked.txt" || finish "FAIL apilayer: the gateway was not asked with the saved key"
run_as rm -f files/rootfs/root/.config/termant/apilayer.json

# Back to the real models and the settings from before.
kill $fake_model 2>/dev/null; fake_model=
kill $fake_draw 2>/dev/null; fake_draw=
kill $fake_apilayer 2>/dev/null; fake_apilayer=
run_as rm -f files/rootfs/root/.config/opencode/agents/poet.md
sleep 2
adb shell am force-stop "$PKG"
if [ -n "$had_keys" ]; then adb shell "run-as $PKG sh -c 'cat > $KEYS'" < "$keys_before"; else run_as rm -f "$KEYS"; fi
rm -f "$keys_before"
adb shell "run-as $PKG sh -c 'cat > shared_prefs/termant.xml'" < "$OUT/prefs-before-helpers.xml"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 8

echo "Voice button: this emulator has no speech service, so only that nothing breaks"
tap_on 'content-desc="Speak"' || finish "FAIL microphone button not found"
sleep 3
shot 24-voice
adb logcat -d -s Termant:I | grep 'voice:' > "$OUT/voice.txt"
adb shell pidof "$PKG" >/dev/null || finish "FAIL the app stopped when the microphone was tapped"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 3

echo "MCP: OpenCode starts a server added in Settings (reported, does not fail the test)"
adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/mcp-ci.sh'" < android/ci/mcp-server.sh
adb shell am force-stop "$PKG"
run_as cat shared_prefs/termant.xml > "$OUT/prefs-mcp.xml"
python3 - "$OUT/prefs-mcp.xml" <<'PY'
import sys
path = sys.argv[1]
text = open(path).read()
text = text.replace('</map>', '    <string name="mcp_servers">{&quot;ci&quot;:&quot;bash /root/mcp-ci.sh&quot;}</string>\n</map>')
open(path, 'w').write(text)
PY
adb shell "run-as $PKG sh -c 'cat > shared_prefs/termant.xml'" < "$OUT/prefs-mcp.xml"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 8
if ask 'Say%shi%sin%sone%sword' && wait_for_reply 80; then echo "chat with an MCP server: answered" > "$OUT/mcp.txt"; else echo "chat with an MCP server: NOT answered" > "$OUT/mcp.txt"; fi
run_as cat files/rootfs/root/.config/opencode/opencode.jsonc > "$OUT/opencode.jsonc" 2>&1
echo "requests the MCP server got:" >> "$OUT/mcp.txt"
run_as cat files/rootfs/root/mcp-ci.log >> "$OUT/mcp.txt" 2>&1
if grep -q '^tools/list' "$OUT/mcp.txt"; then echo "MCP: connected" >> "$OUT/mcp.txt"; else echo "MCP: NOT connected" >> "$OUT/mcp.txt"; fi
cat "$OUT/mcp.txt"
sleep 2
shot 25-mcp

echo "Tools: GitHub token, web search, screen control"
open_history || finish "FAIL menu button not found for the tools test"
sleep 1
tap_on 'content-desc="Settings"' || finish "FAIL Settings button not found for the tools test"
sleep 1
tap_on 'content-desc="Phone"' || finish "FAIL the Settings Phone page did not open"
sleep 2
open_section 'TOOLS FOR THE AGENT' || finish "FAIL the Tools section did not expand"
scroll_to GitHub || finish "FAIL GitHub row not found"
tap_on 'content-desc="GitHub"' || finish "FAIL GitHub row could not be tapped"
sleep 2
shot 32-github-dialog
tap_on 'class="android.widget.EditText"'; sleep 1
adb shell input text 'ghp_termantCiNotARealToken0000000000000'
tap_on 'text="Save"' || tap_on 'text="SAVE"' || finish "FAIL Save not found for the GitHub token"
sleep 8
shot 33-github-answer
adb logcat -d -s Termant:I | grep 'github:' > "$OUT/github.txt"
cat "$OUT/github.txt"
grep -q 'github: token check gave' "$OUT/github.txt" || finish "FAIL the GitHub token was not checked"
# GitHub says 401 to a made-up token, and then it must not be kept
if grep -q 'gave 401' "$OUT/github.txt"; then
  run_as grep -q GH_TOKEN files/rootfs/root/.config/termant/keys.env && finish "FAIL a token GitHub refused was saved anyway"
fi
scroll_to 'Screen control' || finish "FAIL Screen control row not found"
tap_on 'content-desc="Screen control"' || finish "FAIL Screen control row could not be tapped"
sleep 2
shot 34-screen-control-ask
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'Open settings' /sdcard/ui.xml" || adb shell "grep -q 'OPEN SETTINGS' /sdcard/ui.xml" || finish "FAIL the screen control explanation did not open"
tap_on 'text="Cancel"' || tap_on 'text="CANCEL"' || adb shell input keyevent 4
sleep 1
leave_phone_settings || finish "FAIL Back arrow not found after the tools rows"
sleep 2

echo "Over other apps: no top capsule in two background work cycles"
count_log() { adb logcat -d -s Termant:I | grep -c "$1"; }
# Also used by the background question notification test below.
wait_count() { # <log text> <minimum number of lines> <seconds>
  for _ in $(seq 1 "$3"); do
    [ "$(count_log "$1")" -ge "$2" ] && return 0
    sleep 1
  done
  return 1
}
adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow
for cycle in 1 2; do
  shown=$(count_log 'capsule: shown')
  start_new_chat || finish "FAIL could not start background test chat $cycle"
  sleep 2
  tap_on 'class="android.widget.EditText"' || finish "FAIL message box not found for background test $cycle"
  adb shell input text 'Write%sa%sshort%sstory%sabout%sa%sriver.%sDo%snot%srun%sany%scommand'
  tap_on 'content-desc="Send"' || finish "FAIL send not found for background test $cycle"
  adb shell input keyevent 3
  sleep 5
  [ "$(count_log 'capsule: shown')" -eq "$shown" ] || { shot "42-unexpected-capsule-$cycle"; finish "FAIL top capsule appeared in cycle $cycle"; }
  shot "42-background-$cycle"
  adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
  wait_for_reply 40 || finish "FAIL background test chat did not finish in cycle $cycle"
  sleep 12
done

echo "gvoice: the voice call inside the app — the server in Ubuntu, the ring, the miss, the retry"
tap_on 'content-desc="Call Termant"' || finish "FAIL the Call button is not on the chat screen"
# the server starts inside Ubuntu, the screen waits for its answer, and the page opens in the
# WebView; under the test's load the asking may take a while, so the ask goes a few times
call_open=0
for i in 1 2 3 4 5; do
    sleep 8
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb pull /sdcard/ui.xml "$OUT/gvoice-ui.xml" >/dev/null 2>&1
    if grep -q 'android.webkit.WebView' "$OUT/gvoice-ui.xml"; then call_open=1; break; fi
done
[ "$call_open" = "1" ] \
    || { run_as cat files/gvoice-server.log > "$OUT/gvoice-server.log" 2>/dev/null; shot 53-no-webview; finish "FAIL the call screen did not open inside the app"; }
adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity' > "$OUT/call-activity.txt"
grep -q 'CallActivity' "$OUT/call-activity.txt" || { shot 53-no-activity; finish "FAIL the call screen is not its own activity"; }
shot 53-call-screen
# the page itself is alive: when the call's page wakes, it asks the server for its
# config — the server's own story says so. The line's watch also polls, but only
# the state; the config ask is the page's, so this is how a dark call screen fails
sleep 5
run_as cat files/gvoice-server.log > "$OUT/gvoice-page-alive.log" 2>/dev/null
grep -q 'GET /config' "$OUT/gvoice-page-alive.log" \
    || { shot 53-page-dead; finish "FAIL the call page is dark: it never woke on the server"; }
adb shell input keyevent 4 # back: the call activity ends, the app (and its panel) stays
sleep 2
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb pull /sdcard/ui.xml "$OUT/gvoice-after-back.xml" >/dev/null 2>&1
grep -q 'android.webkit.WebView' "$OUT/gvoice-after-back.xml" 2>/dev/null && { shot 53b-back-failed; finish "FAIL back did not close the call screen"; }
adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity' | grep -q 'MainActivity' || finish "FAIL back did not return to the app"
echo "gvoice: the ring while the app is behind — the notification, and its button, are the call"
adb shell input keyevent 3 # home: the app goes behind; the service, the line, and the watch stay
sleep 3
# the server sits on the phone's own loopback, where there is no curl; the host reaches it
adb forward tcp:18765 tcp:8765 || finish "FAIL the ring: could not reach the call server"
curl -s --max-time 5 'http://127.0.0.1:18765/ring?t=bgtest&miss=60' > /dev/null
sleep 4 # the watch's tick, and the notification it raises
adb shell dumpsys notification --noredact > "$OUT/gvoice-ring-notif.txt" 2>&1
grep -q "Termant is calling" "$OUT/gvoice-ring-notif.txt" || { shot 55-no-ring-notification; finish "FAIL the ring did not reach the app behind"; }
# the line must still be ringing when the shade opens: if the server in Ubuntu
# died under the test's load, the watch has already taken the notification down
curl -s --max-time 5 'http://127.0.0.1:18765/state' | grep -q '"ringing": *true' \
    || { run_as cat files/gvoice-server.log > "$OUT/gvoice-server.log" 2>/dev/null; shot 55-line-gone; finish "FAIL the call server went quiet before the shade opened"; }
# the shade: the statusbar's own command; the button, once the shade shows it; every
# dump is kept, so a shade that hides the card says why
adb shell cmd statusbar expand-notifications 2>/dev/null
sleep 3
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb pull /sdcard/ui.xml "$OUT/55-shade1.xml" >/dev/null 2>&1
if ! adb shell "grep -Eq 'content-desc=\"(Pick up|Uthaao)\"' /sdcard/ui.xml"; then
    sleep 3 # the card may render after the shade settles
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb pull /sdcard/ui.xml "$OUT/55-shade2.xml" >/dev/null 2>&1
fi
# the button's own text is uppercased (PICK UP); its description keeps the name
if adb shell "grep -Eq 'content-desc=\"(Pick up|Uthaao)\"' /sdcard/ui.xml"; then
    tap_on 'content-desc="Pick up"' || tap_on 'content-desc="Uthaao"' || { shot 55-no-pickup; finish "FAIL the ring notification has no pickup"; }
    sleep 4
    adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity' | grep -q 'CallActivity' || { shot 55-no-call; finish "FAIL the pickup did not open the call"; }
    shot 55-background-call
    adb shell input keyevent 4 # back: the call ends, the app comes back
    sleep 2
else
    # the button will not show on this emulator; then it is proven the way the system
    # itself reports it: a "Pick up" action that starts the call activity
    grep -Eq '"(Pick up|Uthaao)" -> PendingIntent.*startActivity' "$OUT/gvoice-ring-notif.txt" \
        || { shot 55-no-pickup; finish "FAIL the ring notification has no pickup"; }
    echo "the button would not show on this emulator; the Pick up action is verified in dumpsys"
    # what the shade looked like without the button, and the line's own story
    adb pull /sdcard/ui.xml "$OUT/55-shade.xml" >/dev/null 2>&1
    adb shell dumpsys notification --noredact > "$OUT/gvoice-ring-shade.txt" 2>&1
    run_as cat files/gvoice-server.log > "$OUT/gvoice-server.log" 2>/dev/null
    curl -s --max-time 5 -X POST 'http://127.0.0.1:18765/cancel' > /dev/null
    sleep 2 # the ring is over before the app comes forward: the watch would otherwise open the call in the app
    adb shell cmd statusbar collapse 2>/dev/null # the shade's own command closes it; back does not, on this build
    sleep 1
    adb shell input keyevent 4 # the shade, if it is still open, closes on back; the launcher does nothing
    sleep 1
    adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
    sleep 3
fi
curl -s --max-time 5 -X POST 'http://127.0.0.1:18765/cancel' > /dev/null
sleep 2 # the watch's tick clears the ringing, and the notification with it
adb shell dumpsys notification --noredact > "$OUT/gvoice-ring-cleared.txt" 2>&1
grep -q "Termant is calling" "$OUT/gvoice-ring-cleared.txt" && { shot 55-ring-lingered; finish "FAIL the ring notification outlived the ring"; }
adb forward --remove tcp:18765
adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity' > "$OUT/after-call-top.txt" 2>&1
open_terminal || {
    shot 55-not-back-to-chat
    cat "$OUT/after-call-top.txt"
    adb shell cmd statusbar collapse 2>/dev/null # a shade that would not let go
    sleep 1
    adb shell am start -W -n "$PKG/.MainActivity" >/dev/null # bring the chat forward one more time
    sleep 3
    open_terminal || finish "FAIL the call's back press did not return to the chat"
}
sleep 3
type_line 'sh%st10.sh'
wait_for_end files/rootfs/root/gv10.txt 90 || { run_as cat files/rootfs/root/gv10.txt > "$OUT/gv10.txt"; shot 54-gvoice-timeout; finish "FAIL the gvoice test did not finish"; }
run_as cat files/rootfs/root/gv10.txt > "$OUT/gv10.txt"
cat "$OUT/gv10.txt"
shot 54-gvoice
grep -q '^gv-ping={"ok": 1}$' "$OUT/gv10.txt" || finish "FAIL the gvoice server is not answering inside the app"
grep -q '^gv-model=yes' "$OUT/gv10.txt" || finish "FAIL the gvoice model is not the one the phone runs"
grep -q '^gv-instruction=yes' "$OUT/gv10.txt" || finish "FAIL the gvoice has no instruction for the voice"
grep -q '^gv-missed=yes' "$OUT/gv10.txt" || finish "FAIL the gvoice ring did not miss"
grep -q '^gv-retry=yes' "$OUT/gv10.txt" || finish "FAIL the gvoice did not book the retry after the miss"
grep -q '^gv-not-declined=yes' "$OUT/gv10.txt" || finish "FAIL the gvoice called a miss a decline"
grep -q '^gv-cancel=yes' "$OUT/gv10.txt" || finish "FAIL the gvoice retry did not go away"
grep -q '^gv-declined=yes' "$OUT/gv10.txt" || finish "FAIL the gvoice decline was not marked"
grep -q '^gv-no-retry-on-decline=yes' "$OUT/gv10.txt" || finish "FAIL the gvoice declined call still books a retry"
grep -q '^gv-transcript=yes' "$OUT/gv10.txt" || finish "FAIL the gvoice did not keep the transcript"
# the test's own ring rang while the chat was on screen, so the call screen the watch
# opens for it sits over the terminal; the back closes the call, and the panel's own
# button takes the terminal down (a second back would only close the keyboard)
adb shell input keyevent 4
sleep 2
adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity' | grep -q 'MainActivity' \
    || { shot 55-call-would-not-close; finish "FAIL the call screen would not go back to the chat"; }
tap_on 'content-desc="Back to the chat"' || { shot 55-still-terminal; finish "FAIL the terminal would not go back to the chat"; }
sleep 2
open_terminal || finish "FAIL Terminal button not found for the screen control test"
sleep 3
# What the user does by hand in Android's Accessibility settings.
adb shell settings put secure enabled_accessibility_services "$PKG/$PKG.ScreenService"
# A photo for `phone look`: a dog in front of a bicycle, with a pickup truck behind (from the darknet
# project's examples; fetched at a fixed revision, not kept in this repository). One copy goes into
# Ubuntu, one into the phone's Pictures as its newest picture.
curl -sSL --fail --retry 3 -o "$OUT/dog.jpg" https://raw.githubusercontent.com/pjreddie/darknet/f6afaabcdf85f77e7aff2ec55c020c0e297c77f9/data/dog.jpg \
  && [ "$(sha256sum < "$OUT/dog.jpg" | cut -d' ' -f1)" = "5a9522051c3cec2bbd2f6323fccba32e8fbf3ddcc2b3e2fd46b04c720bc6f866" ] || finish "FAIL the test photo could not be fetched"
adb push "$OUT/dog.jpg" /data/local/tmp/dog.jpg >/dev/null
run_as cp /data/local/tmp/dog.jpg files/rootfs/root/dog.jpg || adb shell "run-as $PKG sh -c 'cat > files/rootfs/root/dog.jpg'" < "$OUT/dog.jpg"
adb shell mkdir -p /sdcard/Pictures
adb push "$OUT/dog.jpg" /sdcard/Pictures/termant-test-photo.jpg >/dev/null
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/termant-test-photo.jpg >/dev/null 2>&1
rm -f "$OUT/dog.jpg"
adb shell settings put secure accessibility_enabled 1
sleep 6
adb logcat -d -s Termant:I | grep 'screen control:' > "$OUT/screen-control.txt"
cat "$OUT/screen-control.txt"
grep -q 'screen control: on' "$OUT/screen-control.txt" || finish "FAIL Android did not start the screen control service"
type_line 'sh%st5.sh'
wait_for_end files/rootfs/root/result5.txt 220 || { run_as cat files/rootfs/root/result5.txt > "$OUT/result5.txt"; shot 35-screen-timeout; finish "FAIL screen control test did not finish"; }
run_as cat files/rootfs/root/result5.txt > "$OUT/result5.txt"
cat "$OUT/result5.txt"
sleep 2
shot 35-after-screen-control
grep -q '^screen-exit=0' "$OUT/result5.txt" || finish "FAIL phone screen"
grep -q '^App: ' "$OUT/result5.txt" || finish "FAIL phone screen did not describe the screen"
grep -q '^apps-exit=0' "$OUT/result5.txt" || finish "FAIL phone apps"
grep -q '^app-exit=0' "$OUT/result5.txt" || finish "FAIL phone app"
grep -q '^app-opened=yes' "$OUT/result5.txt" || finish "FAIL phone app did not bring the Settings app to the screen"
run_as cat files/rootfs/root/screen-ocr.txt > "$OUT/screen-ocr.txt" 2>/dev/null
adb logcat -d -s Termant:I | grep 'mirage:' > "$OUT/mirage-log.txt"; cat "$OUT/mirage-log.txt"
grep -q '^ocr-exit=0' "$OUT/result5.txt" || finish "FAIL phone screen ocr"
grep -q '^Read from a picture of the screen by Mirage' "$OUT/screen-ocr.txt" || finish "FAIL phone screen ocr did not read a picture of the screen"
grep -q '^ocr-item=[0-9]' "$OUT/result5.txt" || finish "FAIL the picture of Settings was read without its \"Network & internet\""
grep -q '^ocr-tap-exit=0' "$OUT/result5.txt" || finish "FAIL phone tap on an item seen in the picture"
grep -q '^ocr-tap-opened=yes' "$OUT/result5.txt" || finish "FAIL the tap on \"Network & internet\" as seen in the picture did not open that page"
grep -q '^ocr-again-exit=0' "$OUT/result5.txt" || finish "FAIL the second phone screen ocr"
# what is in a photo and where
for f in look-file look-screen look-last; do run_as cat files/rootfs/root/$f.txt > "$OUT/$f.txt" 2>/dev/null; done
grep -q '^look-file-exit=0' "$OUT/result5.txt" || finish "FAIL phone look FILE"
grep -q '^look-file-head=yes' "$OUT/result5.txt" || finish "FAIL phone look FILE did not name the picture and its size"
grep -q '^look-file-dog=yes' "$OUT/result5.txt" || finish "FAIL phone look did not find the dog in the photo"
grep -q '^look-file-dog-left=yes' "$OUT/result5.txt" || finish "FAIL phone look did not place the dog on the left of the photo"
grep -q '^look-relative=yes' "$OUT/result5.txt" || finish "FAIL phone look with a file name relative to the folder"
grep -q '^look-missing-exit=1' "$OUT/result5.txt" || finish "FAIL phone look accepted a file that is not there"
grep -q '^look-not-a-picture-exit=1' "$OUT/result5.txt" || finish "FAIL phone look accepted a file that is no picture"
grep -q '^look-usage-exit=1' "$OUT/result5.txt" || finish "FAIL phone look accepted two files"
grep -q '^look-screen-exit=0' "$OUT/result5.txt" || finish "FAIL phone look (the screen)"
grep -q '^look-screen-head=yes' "$OUT/result5.txt" || finish "FAIL phone look did not look at a picture of the screen"
grep -q '^look-last-exit=0' "$OUT/result5.txt" || finish "FAIL phone look last"
grep -q '^look-last-head=yes' "$OUT/result5.txt" || finish "FAIL phone look last did not take the newest picture on the phone"
grep -q '^look-last-dog=yes' "$OUT/result5.txt" || finish "FAIL phone look last did not find the dog"
run_as cat files/rootfs/root/learn-check.txt > "$OUT/learn-check.txt" 2>/dev/null
run_as cat files/rootfs/root/youtube-search.txt > "$OUT/youtube-search.txt" 2>/dev/null
run_as cat files/rootfs/root/youtube-read.txt > "$OUT/youtube-read.txt" 2>/dev/null
grep -q '^learn-check-exit=0' "$OUT/result5.txt" || finish "FAIL learning (YouTube, skills, today, ElevenLabs keys) inside Ubuntu"
run_as cat files/rootfs/root/team-check.txt > "$OUT/team-check.txt" 2>/dev/null
grep -q '^team-check-exit=0' "$OUT/result5.txt" || finish "FAIL helper agents (the team command, OpenCode with helpers) inside Ubuntu"
grep -q '^team-real-run=yes' "$OUT/result5.txt" || finish "FAIL helper agents: OpenCode did not run with helpers inside Ubuntu"
grep -q '^team-add-exit=0' "$OUT/result5.txt" || finish "FAIL team add"
run_as cat files/rootfs/root/kit-check.txt > "$OUT/kit-check.txt" 2>/dev/null
grep -q '^kit-check-exit=0' "$OUT/result5.txt" || finish "FAIL the kit (undo, tidy, study, readfile, me, watch, diary, draw, apilayer, attached files) inside Ubuntu"
grep -q '^gallery-exit=0' "$OUT/result5.txt" || finish "FAIL phone gallery did not put a picture into the phone's gallery"
grep -q '^gallery-said=yes' "$OUT/result5.txt" || finish "FAIL phone gallery did not say where the copy is"
grep -q '^gallery-not-a-picture-exit=1' "$OUT/result5.txt" || finish "FAIL phone gallery took a file that is no picture"
grep -q '^draw-command=yes' "$OUT/result5.txt" || finish "FAIL draw is not a command in Ubuntu"
grep -q '^phone-draw=yes' "$OUT/result5.txt" || finish "FAIL phone draw does not lead to draw"
grep -q '^apilayer-command=yes' "$OUT/result5.txt" || finish "FAIL apilayer is not a command in Ubuntu"
grep -q '^apilayer-no-key=yes' "$OUT/result5.txt" || finish "FAIL apilayer without a key does not say that it needs one"
grep -q '^every-rule-exit=0' "$OUT/result5.txt" || finish "FAIL phone rule add every 20m"
grep -q '^bad-every-exit=1' "$OUT/result5.txt" || finish "FAIL a rule for every 5 minutes was accepted"
grep -q '^bad-job-exit=1' "$OUT/result5.txt" || finish "FAIL phone job without a task was accepted"
grep -q '^notifications-said=yes' "$OUT/result5.txt" || finish "FAIL phone notifications did not say how to allow it"
grep -q '^sms-alone-said=yes' "$OUT/result5.txt" || finish "FAIL phone sms in a job the agent does alone was not held back"
grep -q '^voice-add-exit=0' "$OUT/result5.txt" || finish "FAIL phone voice add"
grep -q '^say-exit=0' "$OUT/result5.txt" || finish "FAIL phone say with ElevenLabs keys"
grep -q '^say-second-key=yes' "$OUT/result5.txt" || finish "FAIL phone say did not move on to the second ElevenLabs key"
grep -q '^say-skips-used-up-key=yes' "$OUT/result5.txt" || finish "FAIL phone say asked the used-up ElevenLabs key again"
grep -q '^voice-report=yes' "$OUT/result5.txt" || finish "FAIL phone voice did not report the keys"
grep -q '^play-exit=0' "$OUT/result5.txt" || finish "FAIL phone play"
grep -q '^play-length=yes' "$OUT/result5.txt" || finish "FAIL phone play did not play the one-second sound"
grep -q '^play-not-a-sound-exit=1' "$OUT/result5.txt" || finish "FAIL phone play accepted a file that is no sound"
grep -q '^play-missing-exit=1' "$OUT/result5.txt" || finish "FAIL phone play accepted a file that is not there"
grep -q '^gemini-add-exit=0' "$OUT/result5.txt" || finish "FAIL phone voice gemini add"
grep -q '^gsay-exit=0' "$OUT/result5.txt" || finish "FAIL phone say with the Gemini voice"
grep -q '^gsay-said=yes' "$OUT/result5.txt" || finish "FAIL the Gemini voice did not say who spoke"
grep -q '^gsay-asked=yes' "$OUT/result5.txt" || finish "FAIL the Gemini voice did not ask Google with the saved key"
grep -q '^gsay-wav=yes' "$OUT/result5.txt" || finish "FAIL the Gemini sound is not a 24 kHz WAV the phone can play"
grep -q '^gplay-exit=0' "$OUT/result5.txt" || finish "FAIL phone play with the Gemini sound"
grep -q '^gplay-length=yes' "$OUT/result5.txt" || finish "FAIL the phone did not play the one-second Gemini sound"
grep -q '^gvoice-report=yes' "$OUT/result5.txt" || finish "FAIL phone voice did not report the Gemini key"
grep -q '^gbad-fell-back=yes' "$OUT/result5.txt" || finish "FAIL a refused Gemini key did not fall back to the phone's own voice"
grep -q '^gengine-switch=yes' "$OUT/result5.txt" || finish "FAIL the voice engine could not be changed"
grep -q '^swipe-exit=0' "$OUT/result5.txt" || finish "FAIL phone swipe"
grep -q '^swipe-moved=yes' "$OUT/result5.txt" || finish "FAIL after a swipe the screen was described as before it"
grep -q '^tap-exit=0' "$OUT/result5.txt" || finish "FAIL phone tap by words"
grep -q '^tap-number-exit=0' "$OUT/result5.txt" || finish "FAIL phone tap by number"
grep -q '^key-back-exit=0' "$OUT/result5.txt" || finish "FAIL phone key back"
grep -q '^key-home-exit=0' "$OUT/result5.txt" || finish "FAIL phone key home"
# on the launcher there is no text box with the cursor: copy is refused, or a harmless no-op
grep -Eq '^key-copy-exit=[01]' "$OUT/result5.txt" || finish "FAIL phone key copy did not answer"
grep -q 'Pressed copy\|no text box with the cursor to copy' "$OUT/result5.txt" || finish "FAIL phone key copy did not say what it did"
grep -q '^seq-exit=0' "$OUT/result5.txt" || finish "FAIL phone seq"
grep -q '^In one go: key home, key notifications, key back' "$OUT/result5.txt" || finish "FAIL phone seq did not say what it did"
grep -q '^bad-key-exit=1' "$OUT/result5.txt" || finish "FAIL phone key accepted an unknown key"
grep -q '^bad-app-exit=1' "$OUT/result5.txt" || finish "FAIL phone app accepted an unknown app"
grep -q '^return-exit=0' "$OUT/result5.txt" || finish "FAIL phone app could not bring Termant back"
grep -q '^cred: password=ci-token-not-real' "$OUT/result5.txt" || finish "FAIL git was not given the GitHub token"
grep -q '^cred: username=ci-user' "$OUT/result5.txt" || finish "FAIL git was not given the GitHub account name"
grep -q '^other: password=ci-token-not-real' "$OUT/result5.txt" && finish "FAIL the GitHub token was offered to another site"
grep -q '^git-name=ci-user' "$OUT/result5.txt" || finish "FAIL git did not get the account's name for commits"
grep -q '"websearch"' "$OUT/result5.txt" || finish "FAIL web search is not in the agent's settings"
grep -q '"provider": *"exa"' "$OUT/result5.txt" || finish "FAIL web search has no search service chosen"
grep -q '^persona-file=kept' "$OUT/result5.txt" || finish "FAIL the persona file was not written before the agent"
grep -q '^persona-bytes=0' "$OUT/result5.txt" || finish "FAIL the persona file is not empty though no persona is chosen"

echo "Questions from the agent: notification outside, answers inside Termant"
# guest-test5 returned using the actual launcher intent (phone app Termant).
# It must restore the terminal, not silently focus the persona search box.
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell cat /sdcard/ui.xml > "$OUT/terminal-after-launcher.xml"
python3 - "$OUT/terminal-after-launcher.xml" <<'PYTERMINAL' || finish "FAIL launcher return did not preserve terminal"
import sys, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
assert any(n.get('content-desc') == 'Back to the chat' for n in root.iter()), 'terminal back button missing'
assert not any(n.get('content-desc') == 'Search personas' for n in root.iter()), 'persona search replaced terminal'
PYTERMINAL
notices=$(count_log 'ask: shown as a notification')
type_line 'sh%st6.sh'
wait_count 'ask: shown as a notification' $((notices + 1)) 40 || finish "FAIL no notification for the background question"
adb shell dumpsys notification --noredact > "$OUT/ask-notification.txt" 2>&1
grep -q 'CI: which one?' "$OUT/ask-notification.txt" || finish "FAIL background question notification missing text"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
wait_for_tap() { # <UI selector> <seconds>
  for _ in $(seq 1 "$2"); do
    tap_on "$1" && return 0
    sleep 1
  done
  return 1
}
wait_for_tap 'text="Alpha"' 30 || finish "FAIL the first question was not shown in Termant"
wait_for_question() { # <question text> <seconds>
  for _ in $(seq 1 "$2"); do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    adb shell "grep -Fq '$1' /sdcard/ui.xml" && return 0
    sleep 1
  done
  return 1
}
wait_for_question 'CI: type a word' 30 || finish "FAIL the typed question was not shown"
tap_on 'class="android.widget.EditText"' || finish "FAIL no answer field on the typed question"
adb shell input text 'hello'
adb shell input keyevent 4 # hide keyboard if it obscures Send
wait_for_tap 'resource-id="android:id/button1"' 15 || finish "FAIL no send button on typed question"
wait_for_question 'CI: skip this one' 30 || finish "FAIL the third question did not appear"
wait_for_tap 'resource-id="android:id/button2"' 15 || finish "FAIL no skip button on the third question"
wait_for_tap 'text="One"' 30 || finish "FAIL the inside-Termant question did not appear"
wait_for_end files/rootfs/root/result6.txt 20 || { run_as cat files/rootfs/root/result6.txt > "$OUT/result6.txt"; finish "FAIL the questions test did not finish"; }
run_as cat files/rootfs/root/result6.txt > "$OUT/result6.txt"
cat "$OUT/result6.txt"
adb logcat -d -s Termant:I | grep 'capsule:\|ask:' > "$OUT/overlay.txt"
grep -q 'ask: shown as a notification' "$OUT/overlay.txt" || finish "FAIL no background question notification"
grep -q '^ask1-exit=0 answer=Alpha$' "$OUT/result6.txt" || finish "FAIL the chosen answer did not come back"
grep -q '^ask2-exit=0 answer=hello$' "$OUT/result6.txt" || finish "FAIL the typed answer did not come back"
grep -q '^ask3-exit=1' "$OUT/result6.txt" || finish "FAIL a skipped question still gave an answer"
grep -q '^ask-usage-exit=1' "$OUT/result6.txt" || finish "FAIL phone ask without a question was accepted"
grep -q '^ask-many-exit=1' "$OUT/result6.txt" || finish "FAIL phone ask accepted too many choices"
grep -q '^ask4-exit=0 answer=One$' "$OUT/result6.txt" || finish "FAIL the answer given inside Termant did not come back"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 3
# The question test returns to the terminal, whose own Menu is not the chat drawer.
# Close the terminal first when it is visible, then require the chat controls.
if tap_on 'content-desc="Back to the chat"'; then sleep 2; fi
open_history || finish "FAIL chat menu not found after the questions test"
sleep 1
tap_on 'content-desc="Settings"' || finish "FAIL Settings not found after the questions test"
sleep 1
tap_on 'content-desc="Phone"' || finish "FAIL the Settings Phone page did not open"
sleep 2
open_section 'TOOLS FOR THE AGENT' || finish "FAIL the Tools section did not expand"
scroll_to 'Screen control' || finish "FAIL Screen control row not found"
shot 36-screen-control-on
leave_phone_settings || finish "FAIL could not leave screen-control settings"
sleep 2

echo "Web search and another app from the chat (reported, do not fail the test: they need the model to choose the tool)"
start_new_chat
sleep 2
if ask 'Search%sthe%sweb%sfor%sthe%snewest%sstable%sPython%sversion%sand%stell%sme%sthe%snumber'; then
  for i in 1 2 3 4 5 6; do sleep 2; shot "37-search-$i"; done
  if wait_for_reply 80; then echo "web search request: answered" > "$OUT/search.txt"; else echo "web search request: NOT answered" > "$OUT/search.txt"; fi
  sleep 2
  shot 38-search-done
  adb logcat -d -s Termant:I | grep 'activity:' | tail -n 1 >> "$OUT/search.txt"
  if tail -n 1 "$OUT/search.txt" | grep -q 'search'; then echo "web search: USED" >> "$OUT/search.txt"; else echo "web search: not used" >> "$OUT/search.txt"; fi
  python3 - "$OUT/chat.json" >> "$OUT/search.txt" 2>&1 <<'PY'
import json, sys
m = json.load(open(sys.argv[1]))["messages"]
print("reply:", m[-1]["text"][:600])
print("steps:", m[-1].get("steps"))
PY
  cat "$OUT/search.txt"
fi
if ask 'Open%sthe%sClock%sapp%sand%stell%sme%swhich%sbuttons%sit%sshows.%sThen%scome%sback%sto%sTermant'; then
  for i in 1 2 3 4 5 6; do sleep 3; shot "39-screen-chat-$i"; done
  if wait_for_reply 80; then echo "screen request: answered" > "$OUT/screen-chat.txt"; else echo "screen request: NOT answered" > "$OUT/screen-chat.txt"; fi
  adb logcat -d -s Termant:I | grep 'activity:' | tail -n 1 >> "$OUT/screen-chat.txt"
  python3 - "$OUT/chat.json" >> "$OUT/screen-chat.txt" 2>&1 <<'PY'
import json, sys
m = json.load(open(sys.argv[1]))["messages"]
print("reply:", m[-1]["text"][:600])
print("steps:", m[-1].get("steps"))
PY
  cat "$OUT/screen-chat.txt"
  adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
  sleep 3
  shot 40-screen-chat-done
fi
adb logcat -d -s Termant:I | grep 'activity:' > "$OUT/activity.txt"
# the look test reads the screen with a tool that pauses services like ours; leave it off
# from here. taking the control away by dropping the setting while the app is alive leaves
# the reading pipe aimed at a service that is gone: it keeps failing for a minute or two
# after, and a read that fails is a screen that is not read at all. stop the app first, so
# there is no connection behind to fail on; drop the setting while the app is out; start
# the app again, which stands on the chat's face with the control off
adb shell am force-stop "$PKG"
adb shell settings delete secure enabled_accessibility_services
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 4
# the reading tool and the app's screen control share one reading pipe, and taking the
# control away can leave the pipe stopped for a while after it: the pipe's reading is
# not over until it reads. a read that has nothing of this app in it is not a read at
# all (the tool can write a card of the screen it could not reach), so it goes again
for _ in $(seq 1 60); do
  adb shell rm -f /sdcard/look-back.xml
  adb shell uiautomator dump /sdcard/look-back.xml >/dev/null 2>&1
  if adb shell "grep -q 'package=\"$PKG\"' /sdcard/look-back.xml" 2>/dev/null; then
    adb pull /sdcard/look-back.xml "$OUT/look-back.xml" >/dev/null 2>&1
    break
  fi
  sleep 2
done

# the screen step can leave the agent's question open over the chat (the test does not
# answer it), the work can end on the terminal with its menu or its keyboard on screen,
# on the settings, or behind another app altogether: a dialog on the screen keeps the
# dump of the chat behind it away, and a dump that fails to write leaves the last one on
# the card, which the test would read as the screen. so each read goes to its own card
# and a read that fails is not read; the question is closed; the bar's own back is tapped
# when it stands on the screen, because a tap reaches the terminal's chat chip where the
# back key does not (the terminal's keyboard takes the key away); and the back key takes
# away what else stands over the screen, after the launcher brings Termant home
for _ in 1 2 3 4 5 6 7 8 9 10 11 12; do
  # the card goes away before the read, so a read that fails leaves nothing to read;
  # the last card the test saw is kept on the desk, to be looked at if it does not end well
  adb shell rm -f /sdcard/look-back.xml
  adb shell uiautomator dump /sdcard/look-back.xml >/dev/null 2>&1
  adb pull /sdcard/look-back.xml "$OUT/look-loop-last.xml" >/dev/null 2>&1
  if ! adb shell "grep -q 'package=\"$PKG\"' /sdcard/look-back.xml" 2>/dev/null; then
    adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
    sleep 3
    continue
  fi
  # the chat's face is here: nothing stands over it
  adb shell "grep -q 'content-desc=\"Call Termant\"' /sdcard/look-back.xml" 2>/dev/null && break
  # the agent's question over the chat: the test does not answer it
  if adb shell "grep -q 'Termant asks' /sdcard/look-back.xml" 2>/dev/null; then
    tap_on 'text="SKIP"'; sleep 2; continue
  fi
  # the terminal, the settings, or the voice stand over the chat: the bar's own back
  # comes home
  if adb shell "grep -q 'content-desc=\"Back to the chat\"' /sdcard/look-back.xml" 2>/dev/null; then
    tap_on 'content-desc="Back to the chat"'
    sleep 2
    continue
  fi
  # a menu or a dialog stands over the screen, or another app stands over Termant:
  # the back key takes it away, and the launcher brings Termant home
  adb shell input keyevent 4
  sleep 2
  adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
  sleep 3
done
# if ten tries do not bring the chat's face, the look test would fail a step later with
# a worse name: fail here, with the screen still on the card
adb shell rm -f /sdcard/look-back.xml
adb shell uiautomator dump /sdcard/look-back.xml >/dev/null 2>&1
adb shell "grep -q 'content-desc=\"Call Termant\"' /sdcard/look-back.xml" 2>/dev/null || { shot 25-no-chat; finish "FAIL the chat's face did not come back before the look test"; }

echo "Look: reference dark theme, then Hindi"
open_terminal || finish "FAIL Terminal button not found for the look test"
sleep 4
shot 28-terminal-dark
python3 android/ci/pixel.py "$OUT/28-terminal-dark.png" 90 20 90 28 90 36 60 40 40 30 > "$OUT/terminal-dark.txt" 2>&1
cat "$OUT/terminal-dark.txt"
[ "$(tail -n 1 "$OUT/terminal-dark.txt")" = dark ] || finish "FAIL the terminal is not in the reference dark theme"
tap_on 'content-desc="Back to the chat"' || finish "FAIL Chat button not found in the dark theme"
sleep 2
open_history || finish "FAIL menu button not found for the look test"
sleep 1
tap_on 'content-desc="Settings"' || finish "FAIL Settings button not found for the look test"
sleep 1
tap_on 'content-desc="Phone"' || finish "FAIL the Settings Phone page did not open"
sleep 2
tap_on 'content-desc="Language"' || finish "FAIL Language row not found"
sleep 5
shot 29-settings-hindi
# Changing language recreates the activity and returns to Settings home.
# Reopen Phone to verify the translated legacy settings, rather than assuming
# the previous detail page remains visible across recreation.
tap_on 'content-desc="Phone"' || finish "FAIL Settings Phone page missing after language change"
sleep 2
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'Bhasha (Language)' /sdcard/ui.xml" || finish "FAIL Language row is not in Hindi"
open_section 'AI AGENT' || finish "FAIL Hindi agent settings did not open"
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
# Parse on the host: Android's grep can crash on the long single-line UI XML.
adb shell cat /sdcard/ui.xml > "$OUT/settings-hindi.xml"
python3 - "$OUT/settings-hindi.xml" <<'PYXML' || finish "FAIL Settings sections are not in Hindi"
import sys
import xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
assert any(node.get('text', '').upper() in ('▸ AI AGENT', '▾ AI AGENT')
           for node in root.iter('node'))
PYXML
tap_on 'content-desc="Chat par wapas jayein"' || finish "FAIL Hindi detail back button not found"
sleep 1
tap_on 'content-desc="Chat par wapas jayein"' || finish "FAIL Hindi settings back button not found"
sleep 2
shot 30-chat-hindi
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell "grep -q 'Aur vikalp' /sdcard/ui.xml" || finish "FAIL the chat menu is not in Hindi after choosing it"
start_new_chat || finish "FAIL Hindi New chat menu item not found"
sleep 2
shot 31-welcome-hindi
open_history || finish "FAIL Hindi chat history did not open"
sleep 1
# History opens through the redesigned menu.
sleep 2
shot 41-history-hindi
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -o 'text="[^"]*\(pehle\|Abhi\|ago\)[^"]*"' | head -n 5 > "$OUT/history-hindi.txt"
cat "$OUT/history-hindi.txt"
grep -q ' ago"' "$OUT/history-hindi.txt" && finish "FAIL the chat list still says 'ago' in Hindi"
grep -q 'pehle\|Abhi' "$OUT/history-hindi.txt" || finish "FAIL the chat list shows no time in Hindi"

# Which way every chat message of this test went. At least one must have used the
# server that Termant keeps between messages, or keeping it does not work on a phone.
run_as cat files/rootfs/root/.cache/termant/server.history > "$OUT/server-history.txt" 2>/dev/null
echo "chat messages that started OpenCode themselves: $(grep -c ' own$' "$OUT/server-history.txt"), that used the kept server: $(grep -c ' kept$' "$OUT/server-history.txt")"
grep -q ' kept$' "$OUT/server-history.txt" || finish "FAIL no chat message used the kept OpenCode server"

finish PASS
