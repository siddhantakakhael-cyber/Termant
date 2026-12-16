// Termant for Windows: the main process. It owns the window, the chats, the
// agent, the terminals, the alarms and rules, and the small local server
// through which the `pc` command reaches the app.
const { app, BrowserWindow, ipcMain, Tray, Menu, Notification, dialog, shell, nativeImage, screen, clipboard, globalShortcut, desktopCapturer } = require('electron');
const fs = require('fs');
const os = require('os');
const path = require('path');
const http = require('http');
const crypto = require('crypto');
const { execFile } = require('child_process');
const { Store } = require('./src/store');
const { Agent, PROVIDERS } = require('./src/agent');
const { Schedule, span, clock } = require('./src/schedule');
const { LiveCall } = require('./src/live');
const { PcWorker } = require('./src/pcworker');
const { FrameFeed, grab, screenInfo } = require('./src/frames');
const fast = require('./src/fast');
const { Worker } = require('worker_threads');

const selftestArg = process.argv.find((a) => a.startsWith('--selftest='));
const SELFTEST = selftestArg ? path.resolve(selftestArg.slice('--selftest='.length)) : '';
if (SELFTEST) {
  // A second thread that notices when the main thread stops answering
  const wd = new Worker(path.join(__dirname, 'src/watchdog.js'), { workerData: { dir: SELFTEST } });
  wd.on('message', (m) => { if (m === 'ping') wd.postMessage('pong'); });
  wd.on('error', () => {});
}
const { personaText } = require('./src/agent');
const learning = require('./src/learn');
const { Voice, keysFrom } = require('./src/voice');
const { Team } = require('./src/team');
const attach = require('./src/attach');
const { WebChat } = require('./src/webchat');

const WINDOWS = process.platform === 'win32';
const START_HIDDEN = process.argv.includes('--hidden');

if (process.env.TERMANT_DATA) app.setPath('userData', path.resolve(process.env.TERMANT_DATA));
app.setAppUserModelId('app.termant.windows');
app.commandLine.appendSwitch('autoplay-policy', 'no-user-gesture-required');

if (!SELFTEST && !app.requestSingleInstanceLock()) {
  app.quit();
} else {
  app.on('second-instance', () => showWindow());
  app.whenReady().then(start);
}

let store, settings, agent, schedule, win, tray, quitting = false;
let chats = [], current = null;
// the tasks running now: one per chat, a chat's own task never waits for another chat's
const running = new Map();
let busy = null; // the newest task running now (the board and the selftest read it): { chat, activity, detail, output, startedAt }

/** The task the robot should watch: the newest one running. */
function newestRun() {
  let newest = null;
  for (const run of running.values()) if (!newest || run.startedAt > newest.startedAt) newest = run;
  return newest;
}

/**
 * The task to show for a chat. Its agent task, or the fast answer being read
 * in it — a fast answer cuts in on the chat, so while it streams it is what
 * the chat shows.
 */
function visibleRun(chat) {
  if (!chat) return null;
  if (busy && busy.chat === chat && busy.activity === 'fast') return busy;
  return running.get(chat.id);
}
let notes = [];
let learned = null;
let team = null;
let voice = null;
let webchat = null;
let knownModels = [];
let lastCare = '';
let ringing = null;
let bridge = null;
const asks = new Map();
const terminals = new Map();
let nextTerminal = 1, nextAsk = 1;
const pcDir = app.isPackaged ? path.join(process.resourcesPath, 'pc') : path.join(__dirname, 'resources');
const logLines = [];

function log(text) {
  const line = new Date().toISOString().slice(11, 19) + ' ' + text;
  logLines.push(line);
  if (logLines.length > 2000) logLines.shift();
  if (SELFTEST) {
    try {
      fs.appendFileSync(path.join(SELFTEST, 'app.log'), line + '\n');
    } catch (e) {
      // the folder is made by the test
    }
  }
}

function defaults() {
  const hindi = /^hi\b/i.test(app.getLocale() || '');
  return {
    lang: hindi ? 'hi' : 'en',
    theme: 'dark',
    model: '',
    persona: '',
    workspace: path.join(app.getPath('documents'), 'Termant'),
    auto: true,
    backup: true,
    care: { on: false, times: '09:00, 21:00' },
    webSearch: true,
    keys: {},
    mcp: {},
    github: { token: '', user: '' },
    tray: true,
    autostart: false,
    seenNotice: false,
    voiceKeys: [],
    voiceId: '',
    speak: false,
    userName: 'Siddhanta',
    webOn: true,
    webPassword: '',
    callVoice: 'Puck',
    skydive: true,
    skydiveFps: 1,
    watchFolder: '',
    briefTime: '',
    fast: 'auto',
    liveBlockedUntil: 0,
  };
}

function send(channel, value) {
  if (win && !win.isDestroyed()) win.webContents.send(channel, value);
}

function start() {
  store = new Store(app.getPath('userData'));
  settings = Object.assign(defaults(), store.load('settings.json', {}));
  chats = store.load('chats.json', []);
  notes = store.load('notes.json', []);
  knownModels = store.load('models.json', []);
  learned = new learning.Learned(store.dir);
  try {
    const added = learned.addBuiltIn(path.join(pcDir, 'skills'));
    if (added.length) log('skills that came with the app: ' + added.join(', '));
  } catch (e) {
    log('skills that came with the app: ' + e.message);
  }
  voice = new Voice(store.dir);
  team = new Team(store.dir);
  webchat = new WebChat({
    dir: store.dir,
    log,
    settings: () => settings,
    webState: () => ({ chat: current, busy: visibleRun(current), notices }),
    sendMessage: (text, from) => sendMessage(text, false, undefined, from),
    stop: () => {
      if (!agent) return;
      // the web chat mirrors this chat: closing it stops this chat's task, not another chat's
      const run = running.get(current && current.id);
      if (run && run.child) agent.stop(run.child);
    },
    saveSettings: (patch) => saveSettings(patch),
    webChanged: () => send('web', webchat && webchat.status()),
    picture: (file) => {
      if (!pictureAllowed(file)) return null;
      let size = 0;
      try { size = fs.statSync(String(file)).size; } catch (e) { return null; }
      if (size > 15 * 1000 * 1000) return null;
      const types = { '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.png': 'image/png', '.webp': 'image/webp', '.gif': 'image/gif' };
      const type = types[path.extname(String(file)).toLowerCase()];
      if (!type) return null;
      return { buffer: fs.readFileSync(String(file)), type };
    },
  });
  if (settings.webOn !== false) webchat.start();
  agent = new Agent(path.join(store.dir, 'agent'), pcDir, () => settings, () => team.config());
  writeNotes();
  // OpenCode is started now, so that the first message does not wait for it
  setTimeout(() => {
    try {
      log('startup: checking the agent');
      if (!agent.installed()) { log('startup: the agent is not installed yet'); return; }
      agent.writeConfig(path.join(pcDir, 'AGENTS.md'));
      agent.server();
    } catch (e) {
      log('server: ' + e.message);
    }
  }, 1200);
  schedule = new Schedule(store, () => shellEnv(), {
    ring: (label, late) => ring(label, late),
    changed: () => send('data', data()),
    log,
    // a scheduled job for the agent itself: it takes the job on, in a chat of its
    // own, so it never waits for a task that is running somewhere else
    job: (prompt) => {
      const before = current;
      const jobChat = { id: crypto.randomBytes(6).toString('hex'), title: prompt.slice(0, 60), updated: Date.now(), session: '', messages: [] };
      current = jobChat;
      chats.push(jobChat);
      send('data', data());
      send('chat', chatState());
      const back = () => { if (current === jobChat) current = before; send('chat', chatState()); };
      sendMessage(prompt, true).then(back, (e) => { log('job: ' + (e && e.message || e)); back(); });
    },
  });
  writeNotes();
  startBridge();
  createWindow();
  createTray();
  // Skydive: one key starts it from anywhere (Ctrl+Alt+T keeps the plain voice call).
  // Both work whether or not the window is open.
  globalShortcut.register('CommandOrControl+Alt+T', () => {
    if (live) live.stop();
    else openCallInMain();
  });
  globalShortcut.register('CommandOrControl+Alt+S', () => {
    if (live) live.stop();
    else openSkydive();
  });
  if (SELFTEST && process.env.TERMANT_SELFTEST_SKYDIVE === '1') warmPc();
  schedule.start();
  setInterval(() => { log('main: alive'); }, 10000); // my own heartbeat, for the test's log
  setInterval(careTick, 20000);
  setInterval(clipTick, 5000); // five seconds is plenty for memory
  setInterval(briefTick, 30000);
  startWatcher();
  if (SELFTEST) {
    fs.mkdirSync(SELFTEST, { recursive: true });
    for (const f of ['main.js', 'preload.js', 'ui/index.html', 'ui/app.js', 'ui/liveglue.js', 'ui/sfx.js', 'ui/box.html', 'ui/app-box.js', 'ui/stage.html', 'ui/app-stage.js', 'ui/skydive.html', 'ui/app-skydive.js', 'src/live.js', 'src/frames.js', 'src/pcworker.js', 'test/selftest.js'])
      log('selftest: ' + f + (fs.existsSync(path.join(__dirname, f)) ? ' is there' : ' is MISSING'));
    win.webContents.once('did-finish-load', () => {
      log('selftest: starting');
        require('./test/selftest')({
          app, win, dir: SELFTEST, log, pcDir, agent, schedule, store, shellEnv,
          settings: () => settings, chats: () => chats, logs: () => logLines, busy: () => busy, current: () => current,
          tasks: () => chatState().tasks,
          web: () => webchat && webchat.status(), rendererError: () => rendererError,
          hud: () => hudState(),
          liveOpen: (o) => { if (o && o.skydive) openSkydive(); else openCallInMain(); },
          callOpen: () => openCallInMain(),
          liveWin: () => liveWindow(),
          pcTimings: () => pcTimings.slice(),
          pcWorker: () => makePcWorker(), splitWords,
          workArea: () => screen.getPrimaryDisplay().workArea,
        });
    });
  }
  log('ready done');
}

// ---------------------------------------------------------------- window and tray

function background() {
  return settings.theme === 'light' ? '#f6f8fa' : '#0d1117';
}

/** The last error the window's page printed; the selftest reads it into its result. */
let rendererError = '';

// ---------------------------------------------------------------- the progress pill
// A slim card in the corner of the screen while a task is running: what it is
// doing, the newest line it printed, and for how long. It is there only while
// the work runs — nothing sits on the screen the rest of the time.
let boxWin = null, hudData = null, hudReady = false, hudSent = '';

function boxWindow() {
  if (boxWin) return boxWin;
  boxWin = new BrowserWindow({
    width: 380, height: 76, show: false, frame: false, resizable: false, transparent: true,
    alwaysOnTop: true, skipTaskbar: true, focusable: false, hasShadow: false,
    webPreferences: { contextIsolation: true, nodeIntegration: false, preload: path.join(__dirname, 'preload.js') },
  });
  boxWin.setAlwaysOnTop(true, 'screen-saver');
  boxWin.loadFile(path.join(__dirname, 'ui', 'box.html'));
  boxWin.webContents.on('did-finish-load', () => { hudReady = true; hudSent = ''; paintProgress(); });
  boxWin.on('closed', () => { boxWin = null; hudReady = false; hudData = null; hudSent = ''; });
  return boxWin;
}

function hudPlace(win) {
  const area = screen.getPrimaryDisplay().workArea;
  const b = win.getBounds();
  win.setPosition(area.x + area.width - b.width - 12, area.y + 12);
}

/** While the PC works the pill says what and how long; the rest of the time it is out of the way. */
function paintProgress() {
  const show = (current ? visibleRun(current) : null) || busy;
  if (!show) {
    hudData = null;
    hudSent = '';
    if (boxWin && !boxWin.isDestroyed() && boxWin.isVisible()) boxWin.hide();
    return;
  }
  const data = { activity: show.activity, detail: show.detail || '', output: show.output || '',
    startedAt: show.startedAt || 0, lang: settings.lang };
  hudData = data;
  const win = boxWindow();
  if (!win.isVisible()) {
    hudPlace(win);
    win.showInactive();
  }
  const json = JSON.stringify(data);
  if (hudReady && json !== hudSent) {
    hudSent = json;
    win.webContents.executeJavaScript('progressUpdate(' + json + ')').catch(() => {});
  }
}

/** What the selftest reads off the pill. */
async function hudState() {
  if (!boxWin || boxWin.isDestroyed()) return { visible: false, text: '', data: hudData || null };
  let text = '';
  try { text = await boxWin.webContents.executeJavaScript('document.body.innerText'); } catch (e) { /* not ready */ }
  return { visible: boxWin.isVisible(), text, data: hudData || null };
}

// ---------------------------------------------------------------- Skydive's stage
// The marks over everything on the screen while Skydive works: a ring where it
// points with a word beside it, or a short line of status. The window never
// takes a click (click-through) and never takes the focus.
let stageWin = null, stageReady = false, stageClearTimer = null;

function stageWindow() {
  if (stageWin) return stageWin;
  const area = screen.getPrimaryDisplay().bounds;
  stageWin = new BrowserWindow({
    x: area.x, y: area.y, width: area.width, height: area.height,
    show: false, frame: false, resizable: false, movable: false, transparent: true,
    alwaysOnTop: true, skipTaskbar: true, focusable: false, hasShadow: false, enableLargerThanScreen: true,
    webPreferences: { contextIsolation: true, nodeIntegration: false, preload: path.join(__dirname, 'preload.js') },
  });
  stageWin.setIgnoreMouseEvents(true, { forward: false });
  stageWin.setAlwaysOnTop(true, 'screen-saver');
  stageWin.setFocusable(false);
  stageWin.loadFile(path.join(__dirname, 'ui', 'stage.html'));
  stageWin.webContents.on('did-finish-load', () => { stageReady = true; });
  stageWin.on('closed', () => { stageWin = null; stageReady = false; });
  return stageWin;
}

/** Show a mark from the model. mark: { say } or { x, y (picture pixels), label } */
function stageMark(mark) {
  if (!mark || !live || !live.skydive) return;
  const d = screen.getPrimaryDisplay();
  const win = stageWindow();
  if (!win.isVisible()) { win.setBounds(d.bounds); win.showInactive(); }
  if (stageClearTimer) { clearTimeout(stageClearTimer); stageClearTimer = null; }
  // a point of the picture becomes a point of the window (which is in DIPs)
  const info = liveInfo || { width: 0, height: 0, picW: 0, picH: 0 };
  const payload = { say: mark.say || '', dur: 3200 };
  if (Number.isFinite(mark.x) && Number.isFinite(mark.y) && info.picW) {
    payload.x = Math.round((mark.x * d.size.width) / info.picW);
    payload.y = Math.round((mark.y * d.size.height) / info.picH);
    payload.label = mark.label || '';
    payload.dur = 2600;
  }
  if (stageReady) win.webContents.executeJavaScript('stageMark(' + JSON.stringify(payload) + ')').catch(() => {});
  stageClearTimer = setTimeout(() => {
    stageClearTimer = null;
    if (stageWin && !stageWin.isDestroyed()) {
      stageWin.webContents.executeJavaScript('stageClear()').catch(() => {});
      stageWin.hide();
    }
  }, payload.dur + 300);
}

function stageHide() {
  if (stageClearTimer) { clearTimeout(stageClearTimer); stageClearTimer = null; }
  if (stageWin && !stageWin.isDestroyed()) stageWin.hide();
}

// ---------------------------------------------------------------- the `pc` worker
// The kept PowerShell (src/pcworker.js): the bridge hands it every `pc` call, so
// a command from the chat, the agent or Skydive answers in milliseconds instead
// of starting PowerShell again each time.
let pcWorker = null;
const pcTimings = []; // the last calls: how many milliseconds each took
function makePcWorker() {
  if (!pcWorker && WINDOWS) {
    pcWorker = new PcWorker({ script: path.join(pcDir, 'termant-pc.ps1'), log, cwd: () => settings.workspace || os.homedir() });
  }
  return pcWorker;
}
/** Starts the kept PowerShell now, so that the first pc call does not wait for it. */
function warmPc() {
  const w = makePcWorker();
  if (w) {
    w.start().then(() => log('pc worker: awake'), (e) => log('pc worker: ' + ((e && e.message) || e)));
  }
  return w;
}

/** "pc click 400 300" cut the way a shell cuts a line: the quotes hold a word whole. */
function splitWords(line) {
  const out = [];
  const re = /"([^"]*)"|'([^']*)'|(\S+)/g;
  let m;
  while ((m = re.exec(String(line || '')))) out.push(m[1] != null ? m[1] : m[2] != null ? m[2] : m[3]);
  return out;
}

/** One pc command on the kept PowerShell. Resolves { code, out, err }. */
async function runPcWords(words, cwd) {
  const w = makePcWorker();
  if (!w) return { code: 1, out: '', err: 'the pc command works on Windows only' };
  const t0 = Date.now();
  const r = await w.run(words, null, cwd || settings.workspace || os.homedir());
  pcTimings.push(Date.now() - t0);
  if (pcTimings.length > 50) pcTimings.shift();
  return r;
}

// ---------------------------------------------------------------- the live session (the voice call and Skydive)
// One Gemini Live session at a time. The plain voice call lives in the main
// window's call screen; Skydive lives in its own small bar over the desktop,
// because its whole point is that you go on working in other windows while it
// watches the screen and acts.
let live = null;
// The newest things that happened on the PC (a file in the watched folder, a
// notification, a brief): the phone's page shows them when it next looks.
let notices = [];
let liveTarget = 'main'; // where the words and the sound are: 'main' (the call screen) or 'skydive' (the bar)
let liveWin = null;      // the Skydive bar
let feed = null;         // Skydive's eyes: pictures of the screen
let liveInfo = null;     // the size of the screen pictures
let barTimer = null;

function liveSend(channel, value) {
  if (liveTarget === 'skydive' && liveWin && !liveWin.isDestroyed()) liveWin.webContents.send(channel, value);
  else send(channel, value);
}

/** The Skydive bar lingers a few seconds after a short session, then goes away. */
function scheduleBarHide() {
  const w = liveWin;
  if (barTimer) clearTimeout(barTimer);
  barTimer = setTimeout(() => { barTimer = null; if (!live && w && !w.isDestroyed()) w.hide(); }, 4500);
}

function liveTalk(state) {
  liveSend('live:state', state);
  // the walking of the screen starts once the setup is really done (the flag is set
  // in the same breath as this word is said, so wait a turn)
  const session = live;
  if (state === 'live' && session && session.skydive) {
    setTimeout(() => { if (live === session && session.setupDone) startFeed(); }, 0);
  }
}

/** The mouse pointer in real screen pixels (Skydive rings it on the picture). */
function cursorPhysical() {
  const d = screen.getPrimaryDisplay();
  const p = screen.getCursorScreenPoint();
  const s = d.scaleFactor || 1;
  return { x: Math.round((p.x - d.bounds.x) * s), y: Math.round((p.y - d.bounds.y) * s) };
}

function startFeed() {
  if (feed || !live || !live.skydive) return;
  if (settings.skydive === false) {
    // the switch in Settings: Skydive hears and speaks, but the screen stays private
    log('skydive: the screen is off in Settings');
    liveSend('live:working', 'the screen is off in Settings');
    return;
  }
  feed = new FrameFeed({
    grab: () => grab({
      screen, desktopCapturer, nativeImage: nativeImage || require('electron').nativeImage,
      cursor: cursorPhysical,
    }, { longest: 768 }),
    send: (frame) => {
      if (!live || !live.setupDone) return false;
      liveInfo = frame.info;
      const ok = live.pushFrame(frame.jpeg.toString('base64'));
      if (ok) {
        // the bar shows the newest look at the screen (its own copy, scaled down by CSS)
        liveSend('live:frame', 'data:image/jpeg;base64,' + frame.jpeg.toString('base64'));
      }
      return ok;
    },
    log,
  });
  feed.start();
  log('skydive: looking at the screen');
}

function stopFeed() {
  if (feed) { feed.stop(); feed = null; }
}

/** The Skydive bar (or the window where a call is showing). */
function liveWindow() {
  return liveWin;
}

function skydiveBar() {
  if (liveWin) return liveWin;
  const w = new BrowserWindow({
    width: 520, height: 188, show: false, frame: false, resizable: false, transparent: true, hasShadow: false,
    alwaysOnTop: true, skipTaskbar: true, minimizable: false, maximizable: false, fullscreenable: false,
    title: 'Termant Skydive',
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false },
  });
  liveWin = w;
  w.setAlwaysOnTop(true, 'screen-saver');
  w.loadFile(path.join(__dirname, 'ui', 'skydive.html'));
  const place = () => {
    if (!w || w.isDestroyed()) return;
    const area = screen.getPrimaryDisplay().workArea;
    const b = w.getBounds();
    w.setPosition(Math.round(area.x + (area.width - b.width) / 2), Math.round(area.y + area.height - b.height - 16));
  };
  w.once('ready-to-show', place);
  w.on('closed', () => { if (liveWin === w) liveWin = null; if (live) live.stop(); });
  return w;
}

function startLiveCall(opts) {
  if (live) return;
  opts = opts || {};
  const skydive = !!opts.skydive;
  liveTarget = skydive ? 'skydive' : 'main';
  const key = voice.geminiKey();
  if (!key) {
    liveSend('live:done', 'no-key');
    if (liveTarget === 'skydive') scheduleBarHide();
    liveTarget = 'main';
    return;
  }
  if (Date.now() < (settings.liveBlockedUntil || 0)) {
    const hours = Math.max(1, Math.ceil((settings.liveBlockedUntil - Date.now()) / 3600000));
    liveSend('live:done', 'quota ' + hours + 'h');
    if (liveTarget === 'skydive') scheduleBarHide();
    liveTarget = 'main';
    return;
  }
  const d = screen.getPrimaryDisplay();
  const info = screenInfo(d, 768);
  liveInfo = info;
  if (skydive) warmPc();
  live = new LiveCall({
    key,
    voice: settings.callVoice || 'Puck',
    workspace: settings.workspace,
    persona: personaText(settings.persona || ''),
    context: 'The user is ' + (settings.userName || 'the user') + ' on a Windows PC.',
    skydive,
    // the picture's geometry: the model maps picture points to real screen points
    screenInfo: { realW: info.width, realH: info.height, picW: info.picW, picH: info.picH },
    pcRunner: skydive ? async (command) => {
      const words = splitWords(command);
      words.shift(); // the word `pc` itself
      const r = await runPcWords(words);
      if (feed) feed.poke();
      if (r.code === 0) return r.out || '(done)';
      return 'Error: ' + (r.err || r.out || 'the command failed');
    } : null,
    onState: liveTalk,
    onUserLine: (text) => liveSend('live:user', text),
    onTermantLine: (text) => liveSend('live:termant', text),
    onWorking: (command) => liveSend('live:working', command),
    onOutput: (line) => liveSend('live:output', line),
    onMark: (mark) => { stageMark(mark); liveSend('live:mark', mark); },
    onAudio: (b64) => liveSend('live:audio', b64),
    onDone: (reason) => {
      const where = liveTarget;
      live = null;
      stopFeed();
      stageHide();
      if (reason === 'quota') {
        settings.liveBlockedUntil = Date.now() + 24 * 3600 * 1000;
        store.save('settings.json', settings);
      }
      liveSend('live:done', reason);
      if (where === 'skydive') scheduleBarHide();
      liveTarget = 'main';
    },
  });
  live.start();
}

/** Skydive: the bar comes up over the desktop, takes the microphone and starts. */
function openSkydive() {
  // the key toggles: a second press ends it; the other kind of session is put aside
  if (live && live.skydive) { live.stop(); return; }
  if (live) live.stop();
  const w = skydiveBar();
  const area = screen.getPrimaryDisplay().workArea;
  const b = w.getBounds();
  w.setPosition(Math.round(area.x + (area.width - b.width) / 2), Math.round(area.y + area.height - b.height - 16));
  const wake = () => { if (w && !w.isDestroyed()) w.webContents.send('live:open', { skydive: true }); };
  if (w.webContents.isLoading()) w.webContents.once('did-finish-load', wake);
  else wake();
  w.showInactive();
}

/** The voice call: the call screen in the main window. The page opens the microphone, then asks to start. */
function openCallInMain() {
  // the key toggles: a second press ends it; Skydive is put aside for the call
  if (live && !live.skydive) { live.stop(); return; }
  if (live) live.stop();
  liveTarget = 'main';
  showWindow();
  send('live:open', { skydive: false });
}

ipcMain.on('live:start', (event, skydive) => startLiveCall({ skydive: !!skydive }));
ipcMain.on('live:audio', (event, b64) => { if (live) live.pushAudio(b64); });
ipcMain.on('live:text', (event, text) => { if (live) live.pushText(text); });
ipcMain.on('live:stop', () => { if (live) live.stop(); });
ipcMain.on('skydive:open', () => openSkydive());
ipcMain.on('call:open', () => openCallInMain());

function createWindow() {
  win = new BrowserWindow({
    width: 1120, height: 760, minWidth: 420, minHeight: 480,
    show: !START_HIDDEN,
    backgroundColor: background(),
    icon: path.join(__dirname, 'build', 'icon.png'),
    title: 'Termant',
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false },
  });
  win.removeMenu();
  win.loadFile(path.join(__dirname, 'ui', 'index.html'));
  win.on('close', (event) => {
    // Alarms and rules need the app: closing the window keeps it in the tray.
    if (!quitting && settings.tray && !SELFTEST) {
      event.preventDefault();
      win.hide();
    }
  });
  win.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https?:/.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });
  win.webContents.on('will-navigate', (event, url) => {
    event.preventDefault();
    if (/^https?:/.test(url)) shell.openExternal(url);
  });
  win.webContents.on('console-message', (event, level, message) => {
    if (level >= 2) { rendererError = String(message); log('renderer: ' + message); }
  });
  win.webContents.on('dom-ready', () => { log('window: the dom is ready'); });
  win.webContents.on('did-finish-load', () => { log('window: the page loaded'); });
  win.webContents.on('did-fail-load', (event, code, desc, url) => { log('window: the page did not load (' + code + ' ' + desc + ' ' + url + ')'); });
  win.webContents.on('render-process-gone', (event, details) => { log('window: the page process is gone (' + details.reason + ')'); });
}

function showWindow() {
  if (!win || win.isDestroyed()) return createWindow();
  if (win.isMinimized()) win.restore();
  win.show();
  win.focus();
}

function createTray() {
  try {
    const icon = nativeImage.createFromPath(path.join(__dirname, 'build', 'icon.png')).resize({ width: 16, height: 16 });
    tray = new Tray(icon);
    tray.setToolTip('Termant');
    refreshTrayMenu();
    tray.on('click', showWindow);
  } catch (e) {
    log('no tray: ' + e.message);
  }
}
function refreshTrayMenu() {
  if (!tray) return;
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: 'Open Termant', click: showWindow },
    { label: 'Skydive', accelerator: 'Ctrl+Alt+S', click: () => { if (live) live.stop(); else openSkydive(); } },
    { label: 'Voice call', accelerator: 'Ctrl+Alt+T', click: () => { if (live) live.stop(); else openCallInMain(); } },
    { type: 'separator' },
    { label: 'Quit', click: () => { quitting = true; app.quit(); } },
  ]));
}

app.on('before-quit', () => {
  quitting = true;
  globalShortcut.unregisterAll();
  if (live) live.stop();
  stopFeed();
  if (pcWorker) pcWorker.stop();
  if (webchat) webchat.stop();
  if (schedule) schedule.stop();
  for (const t of terminals.values()) {
    try { t.kill(); } catch (e) { /* already gone */ }
  }
  if (agent) agent.stop();
  if (agent) agent.stopServer();
  try { fs.rmSync(store.file('bridge.json'), { force: true }); } catch (e) { /* nothing to remove */ }
});
app.on('window-all-closed', () => {
  if (!settings || !settings.tray || SELFTEST) app.quit();
});

// ---------------------------------------------------------------- what the screens show

function summaries() {
  return chats.slice().sort((a, b) => b.updated - a.updated)
    .map((c) => ({ id: c.id, title: c.title, updated: c.updated }));
}

function data() {
  return {
    rules: schedule.rules.map((r) => Object.assign({ when: schedule.describe(r) }, r)),
    alarms: schedule.alarms.slice().sort((a, b) => a.at - b.at),
    notes,
    learned: { today: learned.since(1).map((e) => learned.line(e).slice(2)), skills: learned.skills() },
    voiceKeys: keysFrom(settings.voiceKeys).length,
    voiceGemini: !!voice.geminiKey(),
    team: team.list(),
  };
}

function chatState() {
  const here = visibleRun(current);
  return {
    chat: current,
    busy: here ? { activity: here.activity, detail: here.detail, output: here.output || '', startedAt: here.startedAt } : null,
    // the chat's own button: stop when its own task runs, send when it is free
    working: !!here,
    // the board: every task running now, in any chat (a fast answer is too quick to board)
    tasks: [...running.values()].map((r) => ({
      id: r.chat.id,
      title: r.chat.title || 'chat',
      activity: r.activity,
      detail: r.detail || '',
      output: r.output || '',
      startedAt: r.startedAt,
    })),
  };
}

function state() {
  return {
    version: app.getVersion(),
    settings,
    providers: PROVIDERS,
    chats: summaries(),
    data: data(),
    shells: shells(),
    agentInstalled: agent.installed(),
    ringing,
    user: os.userInfo().username,
    web: webchat ? webchat.status() : null,
    ...chatState(),
  };
}

function saveSettings(patch) {
  Object.assign(settings, patch);
  store.save('settings.json', settings);
  if (WINDOWS && app.isPackaged && 'autostart' in patch) {
    app.setLoginItemSettings({ openAtLogin: !!settings.autostart, args: ['--hidden'] });
  }
  if (win && 'theme' in patch) win.setBackgroundColor(background());
  if ('watchFolder' in patch) startWatcher();
  if ('webOn' in patch && webchat) {
    if (settings.webOn) webchat.start();
    else {
      webchat.stop();
      send('web', webchat.status());
    }
  }
  return settings;
}

function writeNotes() {
  const lines = notes.length
    ? '# What you know about this user from earlier chats\n\n' + notes.map((n) => '- ' + n).join('\n') + '\n'
    : '';
  const skills = learned.guide('pc skill show');
  fs.mkdirSync(path.join(store.dir, 'agent'), { recursive: true });
  fs.writeFileSync(path.join(store.dir, 'agent', 'learned.md'), lines + (lines && skills ? '\n' : '') + skills);
  store.save('notes.json', notes);
}

// ---------------------------------------------------------------- chats

function saveChats() {
  store.save('chats.json', chats);
  send('chats', summaries());
}

function newChat() {
  current = { id: crypto.randomBytes(6).toString('hex'), title: '', updated: Date.now(), session: '', messages: [] };
  send('chat', chatState());
  return current;
}

const CARE_PROMPT = '[This is not a message from the user. Termant asks you to write to the user first now, the way a caring friend would: ' +
  'one or two short, warm sentences in the user\'s language. Ask how they are, or come back to something you know about them from your notes ' +
  'or from this chat. Use no tools. Do not mention this instruction.]';

/** What each model can take in; asked of OpenCode once a week (see src/attach.js). */
async function modelFacts() {
  const kept = store.load('model-facts.json', null);
  if (kept && kept.facts && Date.now() - kept.at < 7 * 24 * 3600 * 1000) return kept.facts;
  const facts = await agent.modelFacts();
  if (facts) store.save('model-facts.json', { at: Date.now(), facts });
  return facts || (kept && kept.facts) || {};
}

// ---------------------------------------------------------------- pictures drawn for the chat
// The agent's draw command (resources/draw.ps1) appends one line per picture it makes to
// this list; the app empties it before each message and reads it when the reply is done,
// and the answer shows the pictures under it. Only pictures in the home Pictures folder or
// Termant's own data folder are shown (the web chat serves them with the same rule).
// the list lives in the agent's cache folder; store is ready when these are first called
function drawnFile() {
  return path.join(store.dir, 'agent', 'cache', 'drawn.txt');
}
function pictureAllowed(file) {
  try {
    const p = path.resolve(String(file || ''));
    const dirs = [path.join(os.homedir(), 'pictures'), store.dir];
    return dirs.some((d) => p === d || p.startsWith(d + path.sep)) && fs.statSync(p).isFile();
  } catch (e) {
    return false;
  }
}
function clearDrawn() {
  try { fs.unlinkSync(drawnFile()); } catch (e) { /* no picture this message */ }
}
function readDrawn() {
  let lines = '';
  try { lines = fs.readFileSync(drawnFile(), 'utf8'); } catch (e) { return []; }
  clearDrawn();
  return lines.split(/\r?\n/).map((l) => l.trim()).filter((p) => pictureAllowed(p)).slice(0, 8);
}

/**
 * Sends the user's message to the agent; with own set, the agent writes first
 * by itself (a check-in). from names a message that came from the web chat.
 */
async function sendMessage(text, own, files, from) {
  text = String(text || '').trim();
  files = (Array.isArray(files) ? files : []).map(String).filter((f) => {
    try {
      return fs.statSync(f).isFile();
    } catch (e) {
      return false;
    }
  }).slice(0, attach.MOST);
  if (!text && !files.length) return false;
  clearDrawn();
  // the files go with the message as marks the agent can read: "[file: C:\Users\...\a.png]"
  text = attach.mark(text || 'Look at this file and tell me what is in it.', files);
  if (!current) newChat();
  const chat = current;
  if (!chats.includes(chat)) chats.push(chat);
  // This chat's own task never waits for another chat's; and a fast question
  // (it does not use the agent) may cut in even on a busy chat
  const chatBusy = running.has(chat.id);
  const fastHere = !!(busy && busy.chat === chat && busy.activity === 'fast');
  const fastKey = voice.geminiKey();
  const willBeFast = !own && !!fastKey && fast.eligible(text, files, settings.fast || 'auto');
  // This chat's own task never waits for another chat's. A fast question may
  // cut in on this chat's agent task — it does not touch the agent; one chat
  // reads one fast answer at a time
  if ((chatBusy || fastHere) && !willBeFast) return false;
  if (fastHere && willBeFast) return false;
  if (!own) {
    // the title names an attached file, not its whole path
    if (!chat.title) chat.title = text.replace(/\[file: (?:[^\]\n]*[\\/])?([^\]\n\\/]+)\]/g, '$1').replace(/\s+/g, ' ').slice(0, 80);
    chat.messages.push(Object.assign({ user: true, text }, from ? { from } : {}));
  }
  const reply = { user: false, text: '', steps: [], failed: false, note: '', own: !!own };
  const knownBefore = learned.diary().length;
  let seenBy = '';
  chat.messages.push(reply);
  chat.updated = Date.now();
  saveChats();
  send('chat', chatState());
  let handed = [];
  let run = null;
  const attempt = (model) => agent.run({
    text, session: chat.session, model, cwd: settings.workspace, files: handed,
    log: SELFTEST ? (raw) => fs.appendFileSync(path.join(SELFTEST, 'events.jsonl'), raw + '\n') : null,
    onChild: (child) => { if (run) run.child = child; },
    onEvent: (event) => {
      if (event.kind === 'session') chat.session = event.session;
      if (event.kind === 'text') reply.text = event.text;
      if (event.kind === 'step') reply.steps.push(event.step);
      if (event.activity && run) {
        run.activity = event.activity;
        run.detail = event.detail || '';
        // how far the command that runs now is: the newest line it printed (see src/progress.js)
        run.output = event.output || '';
      }
      send('chat', chatState());
      paintProgress();
    },
  });
  try {
    // The fast path: a plain question goes straight to the model — no agent,
    // no tools, the words start sooner; it may cut in even while this chat's
    // task runs, because it does not touch the agent. A work request or any
    // stumble takes the sure way.
    let fastAnswered = false;
    if (willBeFast) {
      const fastRun = { chat, activity: 'fast', detail: '', startedAt: Date.now(), child: null };
      busy = fastRun;
      send('chat', chatState());
      paintProgress();
      try {
        fastAnswered = await fast.answer({
          key: fastKey,
          lang: settings.lang,
          userName: settings.userName,
          history: chat.messages.slice(0, -1).map((m) => ({ user: !!m.user, text: m.text })),
          onText: (t2) => { reply.text = t2; send('chat', chatState()); paintProgress(); },
        });
        if (fastAnswered) {
          reply.note = 'fast';
          reply.seconds = Math.round((Date.now() - fastRun.startedAt) / 100) / 10;
        }
      } catch (e) {
        log('fast: ' + e.message + ' — the agent takes over');
      }
      if (busy === fastRun) busy = newestRun();
    }
    if (!fastAnswered) {
      if (chatBusy) {
        // the fast road could not answer, and this chat has a task running: leave nothing behind
        chat.messages.splice(chat.messages.indexOf(reply), 1);
        if (!own && chat.messages.length && chat.messages[chat.messages.length - 1].user) chat.messages.pop();
        saveChats();
        send('chat', chatState());
        return false;
      }
      run = { chat, activity: agent.installed() ? 'start' : 'setup', detail: '', startedAt: Date.now(), child: null };
      running.set(chat.id, run);
      busy = run;
      try {
        if (!agent.installed()) {
          await agent.install((fraction, done, total) => {
            run.detail = total ? Math.round(done) + ' / ' + Math.round(total) + ' MB' : Math.round(done) + ' MB';
            send('chat', chatState());
            paintProgress();
          });
          send('installed', true);
        }
        run.activity = 'start';
        run.detail = '';
        send('chat', chatState());
        paintProgress();
        agent.writeConfig(path.join(pcDir, 'AGENTS.md'));
        let first = settings.model;
        if (files.length) {
          // a picture goes to the model itself; when the chosen model cannot see, a free one that can is asked
          const plan = attach.plan(settings.model, files, await modelFacts());
          handed = plan.files;
          first = plan.model || settings.model;
          if (plan.switched) seenBy = first.replace(/^opencode\//, '');
          log('attached: ' + files.length + ' file(s), ' + handed.length + ' handed to ' + (first || 'the default model'));
        }
        let result = await attempt(first);
        // The chosen model gave nothing (down, or its free limit is used up): try other free ones.
        if (result.failed && !result.stopped && !result.steps.length && settings.backup) {
          if (!knownModels.length) {
            knownModels = (await agent.models()) || [];
            store.save('models.json', knownModels);
          }
          const others = knownModels.filter((m) => /^opencode\/.*(free|big-pickle)/.test(m) && m !== settings.model).slice(0, 3);
          for (const model of others) {
            run.activity = 'switch';
            run.detail = model.replace(/^opencode\//, '');
            run.output = '';
            reply.text = '';
            reply.steps = [];
            send('chat', chatState());
            paintProgress();
            log('backup model: ' + model);
            const next = await attempt(model);
            if (!next.failed || next.stopped) {
              result = next;
              if (!next.stopped) reply.note = 'model:' + model.replace(/^opencode\//, '');
              break;
            }
          }
        }
        reply.text = result.text;
        reply.failed = result.failed;
        reply.steps = result.steps;
        if (result.helpers && result.helpers.length) reply.helpers = result.helpers;
        if (result.session) chat.session = result.session;
        if (result.stopped) reply.note = 'stopped';
        else if (seenBy && !reply.note) reply.note = 'saw:' + seenBy;
        reply.seconds = Math.round((Date.now() - run.startedAt) / 100) / 10;
        const drawn = readDrawn();
        if (drawn.length) reply.pictures = drawn;
      } finally {
        running.delete(chat.id);
        if (busy === run) busy = newestRun();
      }
    }
  } catch (e) {
    reply.failed = true;
    reply.text = 'The AI agent could not be set up: ' + (e.message || e) + '\nCheck the internet connection and try again.';
  }
  // what the agent taught itself while it answered is shown under the answer
  const fresh = learned.diary().slice(knownBefore);
  if (fresh.length) reply.learned = fresh.map((e) => learned.line(e).slice(2));
  log('reply: ' + JSON.stringify({ text: reply.text.slice(0, 300), steps: reply.steps, failed: reply.failed, note: reply.note,
    fast: agent.fast, seconds: reply.seconds, learned: reply.learned, helpers: reply.helpers, pictures: reply.pictures }));
  if (settings.speak && !own && !reply.failed && reply.text && (keysFrom(settings.voiceKeys).length || voice.geminiKey())) {
    say(reply.text.replace(/```[\s\S]*?```/g, ' ').replace(/[*_#`>|]/g, ' ')).catch((e) => log('speak: ' + e.message));
  }
  if (own) {
    // a check-in that did not work is not shown; one that did is announced
    if (reply.failed || !reply.text) chat.messages.splice(chat.messages.indexOf(reply), 1);
    else if (!win || !win.isFocused()) notify('Termant', reply.text.slice(0, 200));
    if (!chat.messages.length) chats = chats.filter((c) => c !== chat);
  }
  chat.updated = Date.now();
  saveChats();
  send('chat', chatState());
  paintProgress();
  // a task that finished while the user was in another chat is told off
  if (run && current && current.id !== chat.id) notify('Termant', (reply.failed ? 'Task did not finish: ' : 'Task done: ') + (chat.title || 'chat').slice(0, 60));
  return true;
}

/** The agent writes first, at the times of day chosen in Settings. */
function careTick() {
  const care = settings.care || {};
  if (!care.on || busy) return;
  const now = new Date();
  for (const time of String(care.times || '').split(/[\s,]+/)) {
    const t = clock(time);
    if (!t || t[0] !== now.getHours() || t[1] !== now.getMinutes()) continue;
    const key = now.toDateString() + ' ' + time;
    if (lastCare === key) return;
    lastCare = key;
    sendMessage(CARE_PROMPT, true);
    return;
  }
}

// ---------------------------------------------------------------- the clipboard memory
let clipLast = '';
/**
 * What the user copied, newest first, one JSON line per copy, in a file the
 * agent reads when asked: .termant-clipboard.json next to the work.
 */
let clipBusy = false, clipWarned = false;
function clipTick() {
  if (clipBusy) return;
  clipBusy = true;
  const keep = (text) => {
    clipBusy = false;
    text = String(text || '').trim();
    if (!text || text === clipLast) return;
    clipLast = text;
    try {
      const file = path.join(settings.workspace, '.termant-clipboard.json');
      let old = '';
      try { old = fs.readFileSync(file, 'utf8'); } catch (e) { /* the first copy */ }
      const lines = [JSON.stringify({ at: Date.now(), text: text.slice(0, 500) })]
        .concat(old.split('\n').filter(Boolean)).slice(0, 200);
      fs.writeFileSync(file, lines.join('\n') + '\n');
    } catch (e) { log('clipboard: ' + e.message); }
  };
  if (WINDOWS) {
    // The read happens in another process, because a clipboard read is a COM
    // call and a COM call can wait on another process forever. A hung reader
    // is killed by the timeout; the app keeps running.
    execFile('powershell.exe', ['-NoProfile', '-Command', '[Console]::OutputEncoding=[Text.Encoding]::UTF8; Get-Clipboard -Raw'],
      { windowsHide: true, timeout: 5000, encoding: 'utf8' },
      (error, stdout) => {
        if (error && !clipWarned) { clipWarned = true; log('clipboard: the reader timed out or failed'); }
        keep(error ? '' : stdout);
      });
  } else {
    try { keep(clipboard.readText()); } catch (e) { clipBusy = false; }
  }
}

// ---------------------------------------------------------------- the watched folder
let watchHandle = null, watchPending = null;
/** A new file in the chosen folder makes a toast, so the user hears of it while away. */
function startWatcher() {
  if (watchHandle) { try { watchHandle.close(); } catch (e) { /* already gone */ } watchHandle = null; }
  const dir = String(settings.watchFolder || '');
  if (!dir) return;
  try {
    watchHandle = fs.watch(dir, { recursive: true }, (event, name) => {
      if (!name || /\.(tmp|part|crdownload|dmp)$/i.test(String(name)) || String(name).startsWith('~')) return;
      const full = path.join(dir, String(name));
      const at = Date.now();
      if (watchPending && watchPending.file === full && at - watchPending.at < 2500) return;
      watchPending = { file: full, at };
      setTimeout(() => {
        try { if (!fs.statSync(full).isFile()) return; } catch (e) { return; }
        send('toast', { title: 'New file in ' + path.basename(dir), body: path.basename(full) });
      }, 2500);
    });
  } catch (e) { log('watcher: ' + e.message); }
}

// ---------------------------------------------------------------- the morning brief
let lastBrief = '';
/** At the chosen hour the day starts with a brief: the schedule, the diary, the team. */
const BRIEF_PROMPT = 'Morning brief: aaj ka schedule, kal ka diary, aur team ka recent kaam — teen line me Hinglish me. (This is the daily brief you were asked for.)';
function briefTick() {
  const time = String(settings.briefTime || '');
  if (!time || busy) return;
  const now = new Date();
  const t = clock(time);
  if (!t || t[0] !== now.getHours() || t[1] !== now.getMinutes()) return;
  const key = now.toDateString() + ' ' + time;
  if (lastBrief === key) return;
  lastBrief = key;
  sendMessage(BRIEF_PROMPT, true);
}

// ---------------------------------------------------------------- terminals

let wsl = null;
function shells() {
  if (!WINDOWS) return [{ id: 'bash', name: 'bash' }];
  const list = [{ id: 'powershell', name: 'PowerShell' }, { id: 'cmd', name: 'Command Prompt' }];
  if (wsl) list.push({ id: 'wsl', name: 'Ubuntu (WSL)' });
  return list;
}

function findWsl() {
  if (!WINDOWS) return;
  execFile('wsl.exe', ['-l', '-q'], { windowsHide: true, timeout: 8000, encoding: 'buffer' }, (error, stdout) => {
    const text = stdout ? stdout.toString('utf16le').replace(/\0/g, '').trim() : '';
    wsl = !error && text.length > 0 && !/no installed distributions/i.test(text);
    if (wsl) send('shells', shells());
  });
}

function shellEnv() {
  const env = agent.env();
  // a terminal is the user's own: it keeps their usual settings folders
  for (const name of ['XDG_CONFIG_HOME', 'XDG_DATA_HOME', 'XDG_STATE_HOME', 'XDG_CACHE_HOME', 'OPENCODE_CONFIG_DIR', 'NO_COLOR', 'TERMANT_CHAT']) delete env[name];
  return env;
}

function createTerminal(kind, cols, rows) {
  const pty = require('@lydell/node-pty');
  const table = {
    powershell: ['powershell.exe', ['-NoLogo']],
    cmd: ['cmd.exe', []],
    wsl: ['wsl.exe', []],
    bash: ['/bin/bash', []],
  };
  const [file, args] = table[kind] || table[WINDOWS ? 'powershell' : 'bash'];
  let cwd = settings.workspace;
  try {
    fs.mkdirSync(cwd, { recursive: true });
  } catch (e) {
    cwd = os.homedir();
  }
  const id = nextTerminal++;
  const term = pty.spawn(file, args, { name: 'xterm-256color', cols: cols || 100, rows: rows || 30, cwd, env: shellEnv() });
  terminals.set(id, term);
  term.onData((chunk) => send('term:data', { id, data: chunk }));
  term.onExit(() => {
    terminals.delete(id);
    send('term:exit', { id });
  });
  return { id, name: (shells().find((s) => s.id === kind) || { name: kind }).name };
}

// ---------------------------------------------------------------- alarms, questions, notifications

function notify(title, body) {
  try {
    if (Notification.isSupported()) {
      const n = new Notification({ title: title || 'Termant', body: body || '', icon: path.join(__dirname, 'build', 'icon.png') });
      n.on('click', showWindow);
      n.show();
    }
  } catch (e) {
    log('notification failed: ' + e.message);
  }
  log('notify: ' + title + ' | ' + body);
  send('toast', { title, body });
  notices.push({ at: Date.now(), title: String(title || ''), body: String(body || '') });
  if (notices.length > 10) notices.splice(0, notices.length - 10);
}

function ring(label, late) {
  if (late) return notify(label, 'Missed: the PC was off or Termant was closed.');
  ringing = { label };
  log('ring: ' + label);
  notify(label, 'Termant');
  send('ring', ringing);
  if (win && !win.isDestroyed()) {
    showWindow();
    win.flashFrame(true);
  }
}

function stopRing() {
  ringing = null;
  send('ring', null);
  if (win && !win.isDestroyed()) win.flashFrame(false);
}

function ask(question, choices) {
  return new Promise((resolve) => {
    const id = nextAsk++;
    const timer = setTimeout(() => answer(id, null), 300000);
    asks.set(id, { resolve, timer, question, choices });
    log('ask: ' + question + ' | ' + choices.join(' | '));
    send('ask', { id, question, choices });
    showWindow();
    if (win) win.flashFrame(true);
  });
}

function answer(id, value) {
  const waiting = asks.get(id);
  if (!waiting) return;
  asks.delete(id);
  clearTimeout(waiting.timer);
  if (win && !win.isDestroyed()) win.flashFrame(false);
  send('ask', null);
  waiting.resolve(value);
}

// ---------------------------------------------------------------- the `pc` command's door into the app

function startBridge() {
  const token = crypto.randomBytes(24).toString('hex');
  const server = http.createServer((request, response) => {
    const reply = (code, body) => {
      response.writeHead(code, { 'content-type': 'application/json; charset=utf-8' });
      response.end(JSON.stringify(body));
    };
    if (request.method !== 'POST' || request.headers['x-termant'] !== token) return reply(403, { ok: false, error: 'not allowed' });
    const parts = [];
    request.on('data', (part) => parts.push(part));
    request.on('end', async () => {
      let body = {};
      try {
        body = JSON.parse(Buffer.concat(parts).toString('utf8').replace(/^\uFEFF/, '') || '{}');
      } catch (e) {
        return reply(400, { ok: false, error: 'bad request' });
      }
      try {
        if (request.url === '/pc') {
          // a `pc` command from the terminal of a chat: the kept PowerShell answers it
          const words = Array.isArray(body.w) ? body.w.map(String) : [];
          if (!words.length) return reply(200, { ok: false, error: 'pc: no command given' });
          const r = await runPcWords(words, typeof body.cwd === 'string' && body.cwd ? body.cwd : undefined);
          if (feed) feed.poke();
          if (r.code === 0) return reply(200, { ok: true, text: r.out });
          return reply(200, { ok: false, error: r.err || r.out || 'pc: the command failed' });
        }
        reply(200, { ok: true, text: await command(request.url, body) });
      } catch (e) {
        reply(200, { ok: false, error: String(e.message || e) });
      }
    });
  });
  server.listen(0, '127.0.0.1', () => {
    bridge = { port: server.address().port, token };
    store.save('bridge.json', bridge);
    log('bridge on port ' + bridge.port);
  });
}

function when(ms) {
  const d = new Date(ms);
  const two = (n) => (n < 10 ? '0' : '') + n;
  const day = d.toDateString() === new Date().toDateString() ? '' : d.toDateString().slice(0, 10) + ' ';
  return day + two(d.getHours()) + ':' + two(d.getMinutes());
}

/** Speaks through the window: the Gemini voice (Google's free key) or ElevenLabs; the
  ElevenLabs keys take turns when one is used up. */
async function say(text) {
  const engine = voice.pickEngine(settings.voiceKeys);
  if (!engine) throw new Error('No voice key is saved.');
  if (engine === 'gemini') {
    const spoken = await voice.geminiSpeak(text);
    if (SELFTEST) fs.writeFileSync(path.join(SELFTEST, 'said.wav'), spoken.audio);
    send('voice', spoken.audio.toString('base64'));
    return 'Said with the Gemini voice (Google, your free key)' +
      (spoken.notes.length ? ' (' + spoken.notes.join('; ') + ')' : '') + '.';
  }
  const spoken = await voice.speak(text, settings.voiceKeys, { voice: settings.voiceId });
  if (SELFTEST) fs.writeFileSync(path.join(SELFTEST, 'said.mp3'), spoken.audio);
  send('voice', spoken.audio.toString('base64'));
  return 'Said with ElevenLabs, key ' + spoken.key + ' of ' + keysFrom(settings.voiceKeys).length +
    (spoken.notes.length ? ' (' + spoken.notes.join('; ') + ')' : '') + '.';
}

/** Makes or changes a helper agent; it is also written in the diary of what was learned. */
function teamAdd(name, about, text, model) {
  const told = team.add(name, about, text, model);
  learned.record('helper', String(name).trim().toLowerCase(), String(about).replace(/\s+/g, ' ').trim());
  send('data', data());
  return told;
}

function teamRemove(name) {
  const told = team.remove(name);
  send('data', data());
  return told;
}

async function command(route, body) {
  if (route === '/youtube') {
    if (body.action === 'read') return learning.readText(await learning.youtubeRead(body.id, { lang: body.lang, from: body.from }));
    const list = await learning.youtubeSearch(body.query);
    return learning.searchText(String(body.query).trim(), list);
  }
  if (route === '/skill') {
    let text;
    if (body.action === 'save') text = learned.saveSkill(body.name, body.about, body.steps, body.from);
    else if (body.action === 'show') return learned.showSkill(body.name);
    else if (body.action === 'remove') text = learned.removeSkill(body.name);
    else return learned.listText();
    writeNotes();
    send('data', data());
    return text;
  }
  if (route === '/learned') return learned.sinceText(body.days);
  if (route === '/team') {
    if (body.action === 'add') return teamAdd(body.name, body.about, body.text, body.model);
    if (body.action === 'remove') return teamRemove(body.name);
    if (body.action === 'show') return team.show(body.name);
    return team.listText();
  }
  if (route === '/voice') {
    const keys = keysFrom(settings.voiceKeys);
    if (body.action === 'say') return say(String(body.text || ''));
    if (body.action === 'has') return (keys.length || voice.geminiKey()) ? 'yes' : 'no';
    if (body.action === 'gemini-add') {
      const told = voice.geminiAdd(String(body.key || '').trim());
      send('data', data());
      return told;
    }
    if (body.action === 'gemini-remove') {
      const told = voice.geminiRemove();
      send('data', data());
      return told;
    }
    if (body.action === 'engine') {
      const told = voice.setEngine(String(body.engine || '').trim(), keys);
      send('data', data());
      return told;
    }
    if (body.action === 'voices') return voice.voices(keys);
    if (body.action === 'use') {
      saveSettings({ voiceId: String(body.id || '').trim() });
      send('settings', settings);
      return settings.voiceId ? 'Voice set to ' + settings.voiceId + '.' : 'Back to the usual voice.';
    }
    if (body.action === 'add') {
      const more = keysFrom(keys.concat(keysFrom(body.keys)));
      const added = more.length - keys.length;
      saveSettings({ voiceKeys: more });
      send('settings', settings);
      send('data', data());
      return added + ' key(s) added; ' + more.length + ' ElevenLabs key(s) are saved now.';
    }
    if (body.action === 'retry') {
      voice.forgetRest();
      return 'All keys will be tried again.';
    }
    return voice.report(keys, body.online !== false);
  }
  if (route === '/notify') {
    notify(String(body.title || 'Termant'), String(body.text || ''));
    return 'Notification shown.';
  }
  if (route === '/alarm') {
    const t = clock(body.at);
    if (!t) throw new Error('Give the time as HH:MM on the 24-hour clock, for example: pc alarm 07:00 Wake up');
    const at = new Date();
    at.setHours(t[0], t[1], 0, 0);
    if (at.getTime() <= Date.now()) at.setDate(at.getDate() + 1);
    const id = schedule.addAlarm(at.getTime(), String(body.label || ''), 'alarm');
    return 'Alarm ' + id + ' set for ' + when(at.getTime()) + (body.label ? ' (' + body.label + ')' : '') + '. It rings while Termant is running.';
  }
  if (route === '/timer') {
    const ms = span(body.after);
    if (!ms) throw new Error('Give the time as 30s, 10m or 2h, for example: pc timer 10m Tea');
    const id = schedule.addAlarm(Date.now() + ms, String(body.label || ''), 'timer');
    return 'Timer ' + id + ' rings at ' + when(Date.now() + ms) + (body.label ? ' (' + body.label + ')' : '') + '.';
  }
  if (route === '/alarms') {
    if (body.remove) return schedule.removeAlarm(body.remove) ? 'Removed.' : 'There is no alarm ' + body.remove + '.';
    if (!schedule.alarms.length) return 'No alarms or timers are set.';
    return schedule.alarms.map((a) => a.id + '  ' + a.kind + '  ' + when(a.at) + '  ' + a.label).join('\n');
  }
  if (route === '/ring') {
    ring(String(body.label || 'Termant'), false);
    return 'Ringing. Stop with: pc stop';
  }
  if (route === '/stop') {
    stopRing();
    return 'Stopped.';
  }
  if (route === '/ask') {
    const choices = Array.isArray(body.choices) ? body.choices.map(String).filter(Boolean).slice(0, 6) : [];
    const value = await ask(String(body.question || ''), choices);
    if (value == null) throw new Error('The user did not answer.');
    return value;
  }
  if (route === '/rule') {
    if (body.action === 'add') {
      const rule = schedule.addRule(body.trigger, body.command, body.kind);
      return 'Rule ' + rule.id + ' added: ' + schedule.describe(rule) + (rule.kind === 'agent' ? ' agent: ' : ' -> ') + rule.command;
    }
    if (body.action === 'remove') return schedule.removeRule(body.id) ? 'Rule removed.' : 'There is no rule ' + body.id + '.';
    if (!schedule.rules.length) return 'No rules yet.';
    return schedule.rules.map((r) => r.id + '  ' + (r.enabled ? 'on ' : 'off') + '  ' + schedule.describe(r) + (r.kind === 'agent' ? ' agent: ' : '  ->  ') + r.command).join('\n');
  }
  if (route === '/note') {
    if (body.action === 'add') {
      const text = String(body.text || '').replace(/\s+/g, ' ').trim();
      if (!text) throw new Error('The note is empty.');
      notes.push(text.slice(0, 500));
      learned.record('note', '', text.slice(0, 500));
      writeNotes();
      send('data', data());
      return 'Noted (' + notes.length + ').';
    }
    if (body.action === 'remove') {
      const n = parseInt(body.id, 10);
      if (!(n >= 1 && n <= notes.length)) throw new Error('There is no note ' + body.id + '.');
      notes.splice(n - 1, 1);
      writeNotes();
      send('data', data());
      return 'Note removed.';
    }
    return notes.length ? notes.map((n, i) => (i + 1) + '  ' + n).join('\n') : 'No notes yet.';
  }
  throw new Error('unknown request');
}

// ---------------------------------------------------------------- what the window may ask for

const handlers = {
  state: () => {
    if (wsl === null) findWsl();
    return state();
  },
  'settings:set': (patch) => saveSettings(patch || {}),
  'chat:new': () => {
    newChat();
    return chatState();
  },
  'chat:open': (id) => {
    current = chats.find((c) => c.id === id) || current;
    return chatState();
  },
  'chat:delete': (id) => {
    if (running.has(id) || (busy && busy.chat.id === id)) return summaries();
    chats = chats.filter((c) => c.id !== id);
    if (current && current.id === id) newChat();
    saveChats();
    return summaries();
  },
  // a message, or {text, files} when pictures or files go with it
  'chat:send': (message) => {
    if (message && typeof message === 'object') sendMessage(message.text, false, message.files);
    else sendMessage(message);
    return true;
  },
  'pick:files': async () => {
    const result = await dialog.showOpenDialog(win, { properties: ['openFile', 'multiSelections'], defaultPath: settings.workspace });
    return result.canceled ? [] : result.filePaths.slice(0, attach.MOST);
  },
  'pick:folder': async () => {
    const result = await dialog.showOpenDialog(win, { properties: ['openDirectory', 'createDirectory'], defaultPath: settings.workspace });
    return result.canceled ? '' : result.filePaths[0];
  },
  'capture:screen': async () => {
    // the whole primary screen as a picture, so the model can look at what the user sees
    if (!WINDOWS) return '';
    const stamp = new Date().toISOString().replace(/[:.]/g, '-').slice(0, 19);
    const file = path.join(settings.workspace, 'screen-' + stamp + '.png');
    const ps = '(Add-Type -AssemblyName System.Windows.Forms; '
      + '$b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds; '
      + '$bmp = New-Object System.Drawing.Bitmap $b.Width, $b.Height; '
      + '$g = [System.Drawing.Graphics]::FromImage($bmp); '
      + '$g.CopyFromScreen($b.Location, [System.Drawing.Point]::Empty, $b.Size); '
      + '$bmp.Save(\'' + file.replace(/'/g, "''") + '\'); $g.Dispose(); $bmp.Dispose()) | Out-Null';
    await new Promise((resolve) => execFile('powershell.exe', ['-NoProfile', '-NoLogo', '-Command', ps],
      { windowsHide: true, timeout: 20000 }, () => resolve()));
    try {
      if (fs.statSync(file).size > 0) return file;
    } catch (e) { /* the capture did not land */ }
    return '';
  },
  'chat:stop': (id) => {
    const run = (id && running.get(id)) || (current && running.get(current.id));
    if (run && run.child) agent.stop(run.child);
    return true;
  },
  models: async () => {
    if (!agent.installed()) {
      await agent.install((fraction, done, total) => send('install', { done: Math.round(done), total: Math.round(total) }));
      send('installed', true);
    }
    agent.writeConfig(path.join(pcDir, 'AGENTS.md'));
    const list = await agent.models();
    if (list) {
      knownModels = list;
      store.save('models.json', list);
    }
    return list;
  },
  'care:now': () => {
    if (busy) return false;
    sendMessage(CARE_PROMPT, true);
    return true;
  },
  // Windows has dictation built in: Win+H types what is said into the box that has the focus.
  voice: () => {
    if (!WINDOWS) return false;
    execFile('powershell.exe', ['-NoProfile', '-NoLogo', '-ExecutionPolicy', 'Bypass', '-File', path.join(pcDir, 'termant-pc.ps1'), 'key', 'win+h'],
      { windowsHide: true, timeout: 20000 }, () => {});
    return true;
  },
  'team:add': (h) => teamAdd(h.name, h.about, h.text, h.model),
  'team:remove': (name) => teamRemove(name),
  'pick:folder': async () => {
    const result = await dialog.showOpenDialog(win, { properties: ['openDirectory', 'createDirectory'], defaultPath: settings.workspace });
    return result.canceled || !result.filePaths.length ? null : result.filePaths[0];
  },
  'github:set': async (token) => {
    token = String(token || '').trim();
    if (!token) return saveSettings({ github: { token: '', user: '' } });
    const user = await new Promise((resolve, reject) => {
      const request = require('https').get('https://api.github.com/user', {
        headers: { authorization: 'Bearer ' + token, 'user-agent': 'Termant', accept: 'application/vnd.github+json' },
      }, (response) => {
        const parts = [];
        response.on('data', (p) => parts.push(p));
        response.on('end', () => {
          try {
            const body = JSON.parse(Buffer.concat(parts).toString('utf8'));
            if (response.statusCode === 200 && body.login) resolve(body.login);
            else reject(new Error('GitHub did not accept this token.'));
          } catch (e) {
            reject(new Error('GitHub did not answer properly.'));
          }
        });
      });
      request.on('error', () => reject(new Error('GitHub could not be reached. Check the internet connection.')));
    });
    return saveSettings({ github: { token, user } });
  },
  'term:create': ({ kind, cols, rows }) => createTerminal(kind, cols, rows),
  'term:write': ({ id, data: text }) => {
    const t = terminals.get(id);
    if (t) t.write(text);
  },
  'term:resize': ({ id, cols, rows }) => {
    const t = terminals.get(id);
    if (t && cols > 1 && rows > 1) {
      try { t.resize(cols, rows); } catch (e) { /* the shell has ended */ }
    }
  },
  'term:kill': (id) => {
    const t = terminals.get(id);
    if (t) {
      try { t.kill(); } catch (e) { /* already gone */ }
    }
  },
  'rule:toggle': ({ id, enabled }) => {
    schedule.setEnabled(id, enabled);
    return data();
  },
  'rule:remove': (id) => {
    schedule.removeRule(id);
    return data();
  },
  'alarm:remove': (id) => {
    schedule.removeAlarm(id);
    return data();
  },
  'note:remove': (index) => {
    if (index >= 0 && index < notes.length) notes.splice(index, 1);
    writeNotes();
    return data();
  },
  'ring:stop': () => stopRing(),
  'ask:answer': ({ id, value }) => answer(id, value),
  'open:link': (url) => {
    if (/^https?:/.test(String(url))) shell.openExternal(url);
  },
  'open:folder': () => shell.openPath(settings.workspace),
  'open:file': (file) => {
    const p = String(file || '');
    if (!pictureAllowed(p)) throw new Error('not a picture Termant showed in this chat');
    shell.openPath(p);
  },
};

for (const [name, handler] of Object.entries(handlers)) {
  ipcMain.handle(name, async (event, argument) => {
    try {
      return { ok: true, value: await handler(argument) };
    } catch (e) {
      log(name + ' failed: ' + (e.stack || e));
      return { ok: false, error: String(e.message || e) };
    }
  });
}
