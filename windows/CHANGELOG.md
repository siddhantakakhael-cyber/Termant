# Termant for Windows

## 0.17.0
- The voice call: **Ctrl+Alt+T** (or the tray icon, or the phone button in
  the quick bubble) opens a phone-style call — you talk, Termant talks back,
  out loud, in your own language (Hinglish, Hindi, English). It opens where
  you are: in the main window when it is in front, in the quick bubble
  otherwise, so the call does not need the app open. While the call runs,
  the orb breathes, your words and its words are shown as they are heard,
  and the command it is running on the PC is under them. It can do real work
  mid-call and tell you the result out loud.
- The call speaks with a voice you choose: Settings → Voice → **Call voice**
  has the Live API's thirty voices (Puck, Charon, Kore, Fenrir, Aoede, …).

## 0.16.0
- The quick chat bubble: **Ctrl+Alt+Q** (or the tray icon, or the corner
  robot's right-click menu) pops a small chat over any window — the last few
  lines and a box to send. Ask from there without opening Termant at all:
  the app stays in the tray, the answer comes back into the bubble, and the
  main window stays closed. It pops open and dips away like the corner robot
  does, always stays in front, and is not in the taskbar. **Full chat** opens
  the main window; **×** puts the bubble away.

## 0.15.0
- Several steps in one go: `pc seq "click 640 380" "type hi" "key enter"` runs
  the steps that do not depend on what the window says, and reads the window
  once, after them all. The agent is told the fast way: a command beats a key,
  a key beats a click, and the known steps are batched.

## 0.14.0
- A board above the chat shows every task running now, in any chat: what
  each is doing, how long, the newest line it printed. A click opens that
  chat; the cross stops only that task. When a task you were not watching
  finishes, the app tells you.
- Rules can be jobs for the agent itself: ask "every morning at 8, plan my
  day from yesterday's files" and it runs at the time with the agent's own
  work, not a PowerShell command.

## 0.13.0
- Tasks no longer stand in one line: while a job runs in one chat, another
  job can start in another chat, and the two go at the same time. Each chat
  shows its own work, and its stop button stops only its own job.
- A fast question may be asked even while a chat is working — it goes
  straight to the model and does not wait for the agent.

## 0.10.0
- A role for the chat: Settings -> "Chat persona" (Girlfriend, Employee,
  Secretary, Manager). It changes how the agent speaks, not what it can do.
- The chat moves: a new answer rises into place, a button presses down under
  the cursor, and while the agent works the typing dots keep moving even as
  its words stream in.
- A big job can run three or four helpers at once, one step each, and the
  chat shows each one.

## 0.9.0
- The PC draws pictures from words: ask "a cat at a window, photo" and the finished picture appears under the answer, in the Pictures folder, and in the web chat on the phone. It costs nothing and needs no account or key; `draw` also works by hand in a tab.
- A click on a picture in the chat opens it in the PC's own viewer.

## 0.8.0
- While the PC works, a small card in the corner says what it is doing, how long, and the newest line a running command printed — the same card the phone shows. It goes away when the answer is done.
- The card is out of the way: it sits in the corner, is not in the taskbar, and does not take the focus from what you do.

## 0.7.0
- The chat of the PC opens in a phone's browser: Settings shows the address and a password that keeps strangers out.
- From that page, a voice can wake it by saying "hey Termant" (an iPhone opens the same page in Safari).
- The agent is told your name, so it can address you.
