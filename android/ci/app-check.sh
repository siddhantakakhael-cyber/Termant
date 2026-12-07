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

if [ "$failed" -eq 0 ]; then echo "RESULT: PASS"; else echo "RESULT: FAIL ($failed)"; exit 1; fi
