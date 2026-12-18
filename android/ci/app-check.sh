#!/usr/bin/env bash
# The app, checked as source: the theme the user picks, the skills the user points
# at with an @, and the rules the guest agent must keep. Nothing here needs a
# device or the internet; the build job compiles the rest.
set -u
failed=0

check() { # <name> <command...>
  local name="$1"; shift
  if "$@" >/dev/null 2>&1; then echo "PASS $name"; else echo "FAIL $name"; failed=$((failed + 1)); fi
}

A=android
check "the ember theme exists" grep -q "EMBER = {" $A/src/com/termant/app/Theme.java
check "the theme can be chosen (English)" grep -q "theme_ember" $A/res/values/strings.xml
check "the theme can be chosen (Hindi)" grep -q "theme_ember" $A/res/values-hi/strings.xml
check "the fast answer speaks to the model" grep -q "streamGenerateContent" $A/src/com/termant/app/Fast.java
check "the fast answer keeps a work smell" grep -q "WORK" $A/src/com/termant/app/Fast.java
check "the chat may take the fast road" grep -q "Fast.eligible" $A/src/com/termant/app/Conversation.java
check "the fast answer can be chosen (English)" grep -q "fast_title" $A/res/values/strings.xml
check "the fast answer can be chosen (Hindi)" grep -q "fast_title" $A/res/values-hi/strings.xml
# Typing @ in the message box offers the skills the agent has learned on this phone.
check "the @ offer reads the learned skills" grep -q "learned/skills" $A/src/com/termant/app/Skills.java
check "the @ offer rises from the bottom" grep -q "SheetMotion" $A/res/values/styles.xml
check "a picked skill is pointed at with @" grep -q "Skills.offer" $A/src/com/termant/app/ChatView.java
check "the agent knows an @ is a skill" grep -q "@name" $A/assets/guest/AGENTS.md
check "the microphone is declared" grep -q "RECORD_AUDIO" $A/AndroidManifest.xml

# The model that runs on the phone itself: downloaded from the settings, served by
# llama.cpp built in the guest, and reached by OpenCode through the loopback.
check "the local model keeps its own engine and weights" grep -q "/opt/llama.cpp" $A/src/com/termant/app/LocalModel.java
check "the local weights are checked against their hash" grep -q "sha256sum" $A/src/com/termant/app/LocalModel.java
check "the local model answers on the loopback only" grep -q "127.0.0.1" $A/src/com/termant/app/LocalModel.java
check "OpenCode is told how to reach the local model" grep -q "LocalModel.opencodeProvider" $A/src/com/termant/app/Config.java
check "a message for the local model takes a fresh server" grep -q 'local/\*' $A/src/com/termant/app/Chat.java
check "the local model can be chosen (English)" grep -q "local_title" $A/res/values/strings.xml
check "the local model can be chosen (Hindi)" grep -q "local_title" $A/res/values-hi/strings.xml
check "the local model is in the settings" grep -q "onLocalModel" $A/src/com/termant/app/SettingsView.java
check "a message that is for the local model waits for it" grep -q "LocalModel.ensureServer" $A/src/com/termant/app/Conversation.java
check "the local model is the last model in the line" grep -q "models.add(Config.LOCAL_MODEL_ID)" $A/src/com/termant/app/Conversation.java

# The earlier chats can be found by their words, and one of them can leave
# the app as a note; the agent's face sits on the home screen.
check "the earlier chats can be searched by their words" grep -q "searchHistory" $A/src/com/termant/app/Chat.java
check "a chat can leave the app as a note" grep -q "markdownOf" $A/src/com/termant/app/Chat.java
check "the search box is in the history" grep -q "history_search" $A/src/com/termant/app/ChatView.java
check "the home-screen widget is declared" grep -q "TermantWidget" $A/AndroidManifest.xml
check "the widget is offered in English" grep -q "widget_ready" $A/res/values/strings.xml
check "the widget is offered in Hindi" grep -q "widget_ready" $A/res/values-hi/strings.xml

# The phone's hands: a WhatsApp draft the user presses send, a call the user
# presses green, and the name the user says instead of a number.
check "a WhatsApp draft can be prepared" grep -q 'case "wa"' $A/src/com/termant/app/PhoneBridge.java
check "the draft goes to WhatsApp itself" grep -q "wa.me" $A/src/com/termant/app/PhoneBridge.java
check "a call can be opened for the user" grep -q 'case "call"' $A/src/com/termant/app/PhoneBridge.java
check "a contact name is looked up in the phone" grep -q "phoneNumberOf" $A/src/com/termant/app/PhoneBridge.java
check "the contacts may be read" grep -q "READ_CONTACTS" $A/AndroidManifest.xml
check "the agent knows the phone's hands" grep -q "phone wa" $A/assets/guest/AGENTS.md
check "a draft for nobody is not opened" grep -qF 'phone $1: not opened' $A/assets/guest/phone

# The fast way on another app's screen: keys instead of taps, and several
# steps in one go with the screen read once after them all.
check "several screen steps run in one go" grep -q 'case "seq"' $A/src/com/termant/app/PhoneBridge.java
check "copy and paste are keys" grep -q 'case "copy"' $A/src/com/termant/app/ScreenService.java
check "copy and paste say what they need" grep -q "Copy needs Android 13" $A/src/com/termant/app/ScreenService.java
check "the agent works the screen the fast way" grep -q "Work the screen the fast way" $A/assets/guest/AGENTS.md
check "the agent knows the batched steps" grep -q "phone seq" $A/assets/guest/AGENTS.md

# Puter: the user's own free account draws a picture, with the request
# Puter.js sends, and its token kept where the other keys are.
check "puter can draw in the guest's kit" grep -q "draw_puter" $A/assets/guest/kit
check "the puter request is puter.js's own" grep -q "drivers/call" $A/assets/guest/kit
check "the puter token is saved, hidden from others" grep -q "0o600" $A/assets/guest/kit
check "the agent knows the puter draw" grep -q "draw puter add" $A/assets/guest/AGENTS.md
check "a note cannot keep the puter token" grep -q "puter.token" $A/assets/guest/learn
check "the pretend puter answers the tests" grep -q "def puter" $A/ci/fake_draw.py

# Two chats at a time: the one on screen, and one kept running behind it.
check "the chat keeps a slot behind the screen" grep -q "private Conversation parked" $A/src/com/termant/app/Chat.java
check "a third chat stops the parked task" grep -q "makeRoom" $A/src/com/termant/app/Chat.java
check "a parked task that finishes is told of" grep -q "taskFinished" $A/src/com/termant/app/Chat.java
check "the screen shows the tasks running behind it" grep -q "tasks()" $A/src/com/termant/app/ChatView.java
check "each chat has its own event feed" grep -q "events-" $A/src/com/termant/app/Conversation.java
check "the kept server is only taken when alone" grep -q "mayUseKeptServer" $A/src/com/termant/app/Conversation.java
check "the check-in is kept in the chat it was asked in" grep -q "askedIn" $A/src/com/termant/app/Care.java

G=$A/assets/guest/AGENTS.md
check "a picture question asks about smol" grep -q "ask in one line whether to install it" $G
check "the persona is checked before a reply" grep -q "check it before you reply" $G

# The voice call: the line in Ubuntu, the call as its own activity, and the
# ring the app answers by itself while it is in front.
check "the call is its own activity" grep -q "class CallActivity" $A/src/com/termant/app/CallActivity.java
check "the call activity is declared" grep -q '.CallActivity' $A/AndroidManifest.xml
check "release version is 0.42.0" grep -q 'versionName="0.42.0"' $A/AndroidManifest.xml
check "voice capsule replaces the old bubble" bash -c '! grep -q showBubble "$1"' _ $A/src/com/termant/app/VoiceService.kt
check "capsule tap toggles voice control" grep -q "VoiceService.toggleFromCapsule" $A/src/com/termant/app/Capsule.java
check "voice control requires its actual accessibility binding" grep -q "ScreenReader.isEnabled(this)" $A/src/com/termant/app/MainActivity.java
check "call screen has a compact minimize action" grep -q "minimizeCall" $A/src/com/termant/app/CallActivity.java
check "voice-control Kotlin compilation is in the APK build" grep -q "voiceIntegration" $A/build.sh
check "voice control downloads Hindi Vosk once" grep -q "vosk-model-small-hi-0.22.zip" $A/src/com/termant/app/VoiceService.kt
check "Vosk partials reach the capsule" grep -q "Capsule.voiceListening(phrase)" $A/src/com/termant/app/VoiceService.kt
check "the capsule has the Vosk eyes state" grep -q "state == VOICE" $A/src/com/termant/app/Capsule.java
check "the call's WebView is never recreated mid-call" grep -A3 'CallActivity' $A/AndroidManifest.xml | grep -q "configChanges"
check "the call's mic is granted in place" grep -q "RESOURCE_AUDIO_CAPTURE" $A/src/com/termant/app/CallActivity.java
check "the call page stays inside the app" grep -q "127.0.0.1" $A/src/com/termant/app/CallActivity.java
check "the call's end is the page's own close" grep -q "window.termant" gvoice/index.html
check "the line runs in Ubuntu" grep -q "gvoice/server.py" $A/src/com/termant/app/Gvoice.java
check "a ring finds the call by itself" grep -q "startWatching" $A/src/com/termant/app/TermService.java
check "a miss books the retry, a decline does not" grep -q "def decline_call" gvoice/server.py
check "the line is warmed before the first call" grep -q "prewarmGvoice" $A/src/com/termant/app/TermService.java
check "the watch lives with the service" grep -q "gvoiceWatch" $A/src/com/termant/app/TermService.java
check "a ring behind the app is the notification" grep -q "CALL_RING_ID" $A/src/com/termant/app/TermService.java
check "the notification's button is the pickup" grep -q "callPendingIntent" $A/src/com/termant/app/TermService.java
check "the call asks for microphone permission when requested" grep -q "requestPermissions(new String\[\]{Manifest.permission.RECORD_AUDIO}, REQUEST_CALL_MIC)" $A/src/com/termant/app/MainActivity.java
check "a re-ring of the same stamp says nothing twice" grep -q "lastRing" $A/src/com/termant/app/Gvoice.java
check "the new free models are known" grep -q "muse-ember-1.1-free" $A/src/com/termant/app/Config.java
check "the new free models are known (2)" grep -q "subq-savant-1.4-free" $A/src/com/termant/app/Config.java
check "the new free models are known (3)" grep -q "flint-v1.1-free" $A/src/com/termant/app/Config.java
check "the new free models are known (4)" grep -q "seaglass-alpha-free" $A/src/com/termant/app/Config.java
check "every answer offers the arena its question" grep -q "compare_arena" $A/src/com/termant/app/ChatView.java
check "the compare chip copies the question first" grep -q "setPrimaryClip" $A/src/com/termant/app/ChatView.java
check "the compare chip is offered (English)" grep -q "compare_arena" $A/res/values/strings.xml
check "the compare chip is offered (Hindi)" grep -q "compare_arena" $A/res/values-hi/strings.xml
check "team mode: the three teammates come with Termant" grep -q "write friday" $A/assets/guest/team
check "team mode: ultron is the different one" grep -q "write ultron" $A/assets/guest/team
check "team mode: jarvis is the quick one" grep -q "write jarvis" $A/assets/guest/team
check "team mode: the manual tells the main agent" grep -q "### Team mode" $A/assets/guest/AGENTS.md
check "team mode: the ideas show the team" grep -q "Team: is chai a bad idea at night" $A/res/values/strings.xml
check "team mode: the ideas show the team (Hindi)" grep -q "Team: raat ko chai peena theek hai" $A/res/values-hi/strings.xml
# The default free model: the first the fallback tries, the leaderboard's efficient pick.
check "the default free model is the efficient pick" sh -c "awk '/KNOWN_FREE = \{/{f=1; next} f && /opencode\//{print; exit}' $A/src/com/termant/app/Config.java | grep -q 'opencode/muse-ember-1.1-free'"
check "the fast road is documented with its model" grep -q "gemini-2.5-flash" docs/android.md
check "the fast road's setting is documented" grep -q "Fast answers" docs/android.md

if [ "$failed" -eq 0 ]; then echo "RESULT: PASS"; else echo "RESULT: FAIL ($failed)"; exit 1; fi
