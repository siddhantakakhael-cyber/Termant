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
check "the reference dark palette is used" grep -q 'current = DARK' $A/src/com/termant/app/Theme.java
check "the chat has a three-dot menu" grep -q 'showMore(View anchor)' $A/src/com/termant/app/ChatView.java
check "the top chat and voice tabs stay hidden" grep -q 'segmentWrap.setVisibility(View.GONE)' $A/src/com/termant/app/MainActivity.java
check "the floating card is not shown" grep -q 'Overlay.hide();' $A/src/com/termant/app/TermService.java
check "agent startup is not always called an installation" grep -q 'name="activity_setup">Preparing the AI agent' $A/res/values/strings.xml
check "the Hindi startup label describes preparation" grep -q 'name="activity_setup">AI agent taiyaar ho raha hai' $A/res/values-hi/strings.xml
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
check "chat microphone delegates to its activity without recursion" grep -q 'MainActivity.this.onVoiceToggle();' $A/src/com/termant/app/MainActivity.java
check "composer controls are vertically centered" grep -q 'pill.setGravity(Gravity.CENTER_VERTICAL)' $A/src/com/termant/app/ChatView.java
check "screen agent is offered from the chat menu" grep -q 'R.string.screen_agent_title' $A/src/com/termant/app/ChatView.java
check "screen agent checks the screen before actions" grep -q 'AccessibilityNodeInfo root = safeRoot()' $A/src/com/termant/app/ScreenService.java
check "screen agent makes the approval overlay pass gestures through" grep -q 'Overlay.letThrough(aside)' $A/src/com/termant/app/ScreenService.java

# Removed options remain hidden, but downloaded data is left alone.
check "local model row is hidden" bash -c "! grep -q 'row(c.getString(R.string.local_title)' android/src/com/termant/app/SettingsView.java"
check "fallback does not append the local model" bash -c "! grep -q 'models.add(Config.LOCAL_MODEL_ID)' android/src/com/termant/app/Conversation.java"
check "free backup excludes paid model endpoints" grep -q 'isFree(m) && !all.contains(m)' $A/src/com/termant/app/Config.java
check "tool work is not automatically replayed" grep -q '!done.isEmpty() || !ran.isEmpty()' $A/src/com/termant/app/Conversation.java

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
check "all current personas survive config validation" grep -q 'Persona.valid(prefs(c).getString("persona", ""))' $A/src/com/termant/app/Config.java
check "each agent request carries its own selected persona" grep -q 'Persona.request(personaInstruction, modelRequest)' $A/src/com/termant/app/Conversation.java
check "the model launch has its own progress marker" grep -q 'out.indexOf(Chat.MODEL_MARKER)' $A/src/com/termant/app/Conversation.java

# The voice call: the line in Ubuntu, the call as its own activity, and the
# ring the app answers by itself while it is in front.
check "a live call can return to chat without ending" grep -q 'if (inCall) {' $A/src/com/termant/app/CallActivity.java
check "chat can return to a running call" grep -q 'CallActivity.returnToCall(getContext())' $A/src/com/termant/app/ChatView.java
check "theme has a follow-system mode" grep -q 'UI_MODE_NIGHT_MASK' $A/src/com/termant/app/Theme.java
check "theme defaults to dark for new installs" grep -q 'getString("theme", "dark")' $A/src/com/termant/app/Theme.java
check "launch intro can be skipped" grep -q 'performClick()' $A/src/com/termant/app/IntroView.java
check "the call is its own activity" grep -q "class CallActivity" $A/src/com/termant/app/CallActivity.java
check "the call activity is declared" grep -q '.CallActivity' $A/AndroidManifest.xml
check "the call's WebView is never recreated mid-call" grep -A3 'CallActivity' $A/AndroidManifest.xml | grep -q "configChanges"
check "the call's mic is granted in place" grep -q "RESOURCE_AUDIO_CAPTURE" $A/src/com/termant/app/CallActivity.java
check "the call's WebView mic can open the audio settings" grep -q "MODIFY_AUDIO_SETTINGS" $A/AndroidManifest.xml
check "the wake word is quiet while the call has the mic" grep -q "pauseWake" $A/src/com/termant/app/CallActivity.java
check "the call page asks for the mic again if it is busy" grep -q "askMic" gvoice/index.html
# The screen share: the model's own window on the phone (Skydive-style).
check "the call can share the screen live" grep -q "screenOn" $A/src/com/termant/app/CallActivity.java
check "the frames come from the screen service" grep -q "liveFrame" $A/src/com/termant/app/ScreenService.java
check "the call page sends the frames to Gemini" grep -q "mimeType: 'image/jpeg'" gvoice/index.html
check "the call may tap and type on the screen" grep -q "'tap', 'swipe', 'type', 'key'" gvoice/server.py
# No camera-cutout task capsule may be packaged. Call controls remain bottom-docked.
check "the top task capsule is removed" bash -c "test ! -e android/src/com/termant/app/Capsule.java && ! grep -R -q 'Capsule\.' android/src/com/termant/app --include='*.java'"
check "the call controls are bottom docked" grep -q 'params.gravity = Gravity.BOTTOM' $A/src/com/termant/app/LiveCallDock.java
check "messenger mode is the default" grep -q 'private boolean messengerMode = true' $A/src/com/termant/app/ChatView.java
check "private approvals remain accessible" grep -q 'Ask.askPrivate' $A/src/com/termant/app/ScreenActionApproval.java
check "live approval uses the call dock" grep -q 'LiveCallDock.syncApproval' $A/src/com/termant/app/TermService.java
check "live task status shares the call dock" grep -q 'LiveCallDock.syncStatus' $A/src/com/termant/app/TermService.java
check "the call dock offers live persona selection" grep -q 'showPersonaPicker' $A/src/com/termant/app/LiveCallDock.java
check "persona switch keeps a single call" grep -q 'function switchCallPersona' gvoice/index.html
check "standalone task status is bottom docked" grep -q 'params.y = px(12)' $A/src/com/termant/app/Overlay.java
check "live approval retains scrollable full review" grep -q 'review.addView(request)' $A/src/com/termant/app/LiveCallDock.java
check "the call asks Android for the mic it needs" grep -q "REQ_MIC" $A/src/com/termant/app/CallActivity.java
check "the call page asks for the mic again when it is allowed" grep -q "micReady" gvoice/index.html
check "Vosk libraries are not included in the build" bash -c "! grep -Eq 'fetch_vosk|vosk.jar|libvosk' android/build.sh android/build-real.sh"
check "browser menu opens the user's Android browser" grep -q 'CATEGORY_APP_BROWSER' $A/src/com/termant/app/MainActivity.java
check "browser menu delegates to the activity" grep -q 'case 10: host.onOpenBrowser()' $A/src/com/termant/app/ChatView.java
check "continuous Vosk menu is removed" bash -c "! grep -q 'handsfree_menu_start' android/src/com/termant/app/ChatView.java"
check "screen-only Hindi still uses the local recognizer" grep -q 'new HindiScreenVoice' $A/src/com/termant/app/OfflineScreenAgent.java
check "dictation uses the Google speech service" grep -q "new PhoneMic(context, true)" $A/src/com/termant/app/Voice.java
check "offline speech row is hidden" bash -c "! grep -q 'row(c.getString(R.string.offline_title)' android/src/com/termant/app/SettingsView.java"
check "voice orb is present" grep -q "class VoiceOrb" $A/src/com/termant/app/VoiceOrb.java
check "the call page stays inside the app" grep -q "127.0.0.1" $A/src/com/termant/app/CallActivity.java
check "the call's end is the page's own close" grep -q "window.termant" gvoice/index.html
check "the call has accessible mute and end buttons" grep -q 'id="mute" type="button" aria-label="Mute"' gvoice/index.html
check "screen sharing remains accessible in the call header" grep -q 'id="scr" type="button"' gvoice/index.html
check "the call transcript comes from the real transcript" grep -q "onTranscript('me'" gvoice/index.html
check "the line runs in Ubuntu" grep -q "gvoice/server.py" $A/src/com/termant/app/Gvoice.java
check "a ring finds the call by itself" grep -q "startWatching" $A/src/com/termant/app/TermService.java
check "a miss books the retry, a decline does not" grep -q "def decline_call" gvoice/server.py
check "the line is warmed before the first call" grep -q "prewarmGvoice" $A/src/com/termant/app/TermService.java
check "the watch lives with the service" grep -q "gvoiceWatch" $A/src/com/termant/app/TermService.java
check "a ring behind the app is the notification" grep -q "CALL_RING_ID" $A/src/com/termant/app/TermService.java
check "the notification's button is the pickup" grep -q "callPendingIntent" $A/src/com/termant/app/TermService.java
check "the mic is asked before the first call" grep -q "prewarmCallMic" $A/src/com/termant/app/MainActivity.java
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
