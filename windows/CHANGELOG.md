# Termant for Windows

## 0.22.0
- **Skydive.** A second live session, and this one sees the screen. Press
  **Ctrl+Alt+S** (or the button in the window's side bar) and a small bar
  comes up at the bottom of the screen: the voice opens, you talk in your own
  language, and Termant acts on this PC while you are still speaking. While
  it runs, a picture of the whole desktop goes up on the same realtime stream
  as the microphone — a JPEG cut to about 768 points on its long side, one a
  second while nothing changes, and a fresh one right after every action, with
  a ring drawn where the mouse pointer is. It clicks, types, scrolls and runs
  commands through the same `pc` kit the chat uses, and it can do several
  steps in one go with the new `pc act "click 400 300" "type hi" "key enter"`
  (fast, no screen read). It can point at things with a ring and a label or a
  short line over everything on the screen (a click-through window that never
  takes the focus). The setup asks the server to slide the context window so
  a long session does not fill it, and the session resumes itself when the
  server closes the connection or it drops, so it does not stop at ten
  minutes. The newest realtime models are tried first (`gemini-3.8-live`,
  `gemini-4-live`, then the 2.5 models Skydive needs). The same free Gemini
  key as the voice call; Settings → Skydive.
- **The `pc` command answers at once while the app runs.** A new PowerShell
  used to be started for every `pc` call (half a second or more each, and the
  Windows calls compiled again); now the app keeps one PowerShell open
  (`termant-pc.ps1 --serve`) and every `pc` call — from the chat, the agent,
  a terminal or Skydive — is handed to it through the bridge and answers in
  milliseconds, one at a time and in order. Commands that do not touch the
  mouse or keyboard run in a kept shell inside the live session. If the app
  is not running, `pc` still works the old way (a fresh PowerShell).
- **The little robot and the quick chat bubble are gone.** The corner robot,
  the quick bubble (Ctrl+Alt+Q), the pages behind them and their settings
  have been removed; the voice call now opens only in the chat window, as a
  full sheet over the chat with the same look as the rest of the app (dark or
  light), a type-as-well-as-talk box, and the mark and status lights. The
  card in the corner is a small pill now, and it is there only while a task
  runs — nothing sits on the screen between tasks.
- **A new Skydive icon** (a cloud with a play mark) was added to the icon set
  for both the Windows app and Android.

## 0.21.1
- The web chat (the chat of this PC in a browser on a phone) now tells the
  truth when something is wrong, instead of saying nothing. The password
  screen answers in its own words: when the page cannot reach the PC, when
  the browser will not keep the sign-in (cookies are blocked, or private
  browsing is on — the page says to allow cookies or turn private browsing
  off), and when the PC answers wrongly. A bad answer from the PC can no
  longer leave the phone with a silent, empty page.
- The Settings page now shows every address, not only the first: a PC that
  also has a VPN or a virtual network shows them all, the real Wi-Fi or
  Ethernet one first, so the phone can be pointed at the right door. The
  dead addresses (169.254) go last.
- And the door keeps a diary: the log now says which address signed in,
  which addresses tried the wrong password (how many times), and when it
  bars itself for a minute. Turning the web chat off and on again reuses
  the room instead of building a second one.

## 0.21.0
- The interface now answers back. Every control has a small synthetic sound —
  a tick under the finger, a whoosh when a screen opens and closes, a soft
  chime when the answer arrives, a lift when a message leaves, and a low
  note when something goes wrong. Nothing is recorded or played from a file;
  every sound is a few oscillators made the moment it is wanted, quiet
  enough for a room. The little robot joins in too: two ticks when it sets
  off to walk, a soft note when it comes down. A new switch in
  Settings → Look — **Sound effects** — turns the lot off when the room is
  quiet, on by default.
- And the room moves. A few small lights — warm and cool — drift behind the
  chat like dust in a beam, with a slow band of light scanning the room.
  Screens now arrive with a lift instead of a fade; a dialog materialises
  with a flash of light across its edge; a toast carries a light that
  travels along it; your words and the answers flash once in their own
  colour when they arrive; the composer and the bot's input hold a line of
  light while the hand is in them; the bot's panel sends a light across
  itself the moment it opens; and when the little robot comes down, two
  rings spread out on the floor beneath it, and dust kicks up behind it
  while it walks.
- A PC that asks for less motion keeps the whole design: the dust sits
  still, the lights hold, nothing moves that was not told to.

## 0.20.0
- The interface got its face. The whole UI now reads like a heads-up display:
  two lights instead of one — the warm orange of the brand for anything that
  acts, and a cool cyan for anything that reports. A slow beam scans the line
  under the bot's name, the panel carries the thin corners of a scope, the
  little state word under the name is set in the data font and blinks a block
  while it is not empty, and the window's own status bar keeps the same
  cyan time code.
- The main window came along: the header's underline now fades from a bright
  end of the brand color, your messages carry the accent instead of gray,
  the open chat holds a thin bar of it on the left, the code blocks and the
  running task get the cool edge, the dots that wait for a reply are lit
  instead of muted, the composer sits in a deeper well, and a line of light
  runs across the top of every dialog. Two faint nebulas — warm top right,
  cool bottom left — sit behind all of it in both themes.
- Nothing moved, nothing was removed, and a PC that asks for less motion
  gets the same design with every light at rest.

## 0.19.0
- The bot is alive now, not a metronome: its breath is two waves, its eyes
  wander on their own and ease where they look, it blinks on its own
  schedule, its antenna swings behind the body, and it leans after whatever
  moved it. When it lands somewhere it squashes and springs back, and while
  nothing happens it does small things to itself — a tilt, a hop, an antenna
  wiggle — so it is never still for long.
- **It goes wherever you point it**: a **double tap** on the bot sends it
  *walking* to where your mouse is — it hops there on its own, settles with
  a squash, and remembers the place. Dragging it anywhere still works; it
  leans into the drag now. "Walk to the pointer" is also in its right-click
  menu.
- The bot's panel got the care of a real interface: the little panel that
  drops from it has an icon for every button (no more emoji), buttons that
  are big enough to hit and light up for the hand, a new line that rises in
  when it arrives, a panel that floats above the desktop with its own soft
  shadow, and the composer's glow in the main window. Everything it moves
  moves with the app's language, and a PC that asks for less motion gets
  less motion.

## 0.18.0
- The bot up top: the little robot now comes out **the moment the app
  starts** (not only when it has work), and it keeps the **top middle of
  the screen**, where no window covers it. Drag it wherever you like.
- The robot is the door, the way it should be: **a tap on the bot opens
  the chat right under it** — a panel that drops down from it, over
  whatever you are doing. Another tap puts it away. **Ctrl+Alt+Q** does
  the same. The main window stays closed the whole time: the bot's panel
  asks, works, and answers on its own.
- The panel is a real mini chat now: the last **eight** lines (not three),
  a working line in the app's language while the agent works, **Esc** to
  put it away, and a **🎙 button that speaks instead of typing** — the
  PC's own dictation, in Hindi or English; the bot looks down at its
  panel while it is open.
- The tray menu now **brings the robot back**: **Show the robot** after
  you have hidden it (it was hiding itself with no way out before).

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
