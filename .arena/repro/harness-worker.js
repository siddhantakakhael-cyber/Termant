// Runs the real windows/ui app.js inside jsdom with a CI-shaped state.
const fs = require('fs');
const path = require('path');
const { JSDOM } = require('jsdom');

const UI = '/home/user/Termant/windows/ui';
let html = fs.readFileSync(path.join(UI, 'index.html'), 'utf8');
html = html.replace(/<script[^>]*src=[^>]*><\/script>/g, '');

const dom = new JSDOM(html, { runScripts: 'outside-only', pretendToBeVisual: true, url: 'file:///C:/Termant/ui/index.html' });
const { window } = dom;

const log = (...a) => console.log('[page]', ...a);
for (const k of ['log', 'error', 'warn', 'info']) {
  const orig = window.console[k].bind(window.console);
  window.console[k] = (...a) => { log('console.' + k, ...a); };
}

// ---------------------------------------------------------------- the state, the way main gives it in CI
const settings = {
  workspace: 'C:\\Termant-ws', lang: 'en', theme: 'dark', model: null,
  webOn: true, robot: true, watchFolder: '', briefTime: '7:30',
  liveBlockedUntil: 0, provider: null,
};
const state = {
  version: '0.11.0',
  settings,
  providers: [],
  chats: [{ id: 1, title: 'First chat', updated: Date.now() - 60000 }],
  data: { rules: [], alarms: [], notes: [], learned: { today: [], skills: [] }, voiceKeys: 0, voiceGemini: false, team: [] },
  shells: [{ id: 'powershell', name: 'PowerShell' }],
  agentInstalled: false,
  ringing: false,
  user: 'ci',
  web: { on: true, url: 'https://10.1.0.122:3000/' },
  chat: {
    id: 1, title: 'First chat',
    messages: [
      { role: 'user', text: 'Hello there' },
      { role: 'assistant', text: 'Hello! I am **Termant**. I can run commands and keep notes for you.\n\n```powershell\nGet-Date\n```' },
    ],
  },
  busy: null,
  working: false,
};

const events = {};
const api = {
  call: (name, arg) => {
    log('ipc call', name);
    if (name === 'state') return Promise.resolve(JSON.parse(JSON.stringify(state)));
    if (name === 'models') return Promise.resolve(['gemini-2.5-flash']);
    return Promise.resolve(null);
  },
  on: (channel, cb) => { (events[channel] = events[channel] || []).push(cb); },
  send: (channel, ...a) => { log('ipc send', channel); },
  robot: { move: () => {}, dragEnd: () => {}, menu: () => {}, hide: () => {} },
  quick: { send: () => Promise.resolve(null), toggle: () => Promise.resolve(null), close: () => {}, full: () => {} },
  live: { start: () => Promise.resolve(null), stop: () => Promise.resolve(null), audio: () => {}, open: () => {} },
};
window.termant = api;

// ---------------------------------------------------------------- the scripts
window.eval(fs.readFileSync(path.join(UI, 'icons.js'), 'utf8'));
window.eval(fs.readFileSync(path.join(UI, 'strings.js'), 'utf8'));
console.log('--- loading app.js ---');
window.eval(fs.readFileSync(path.join(UI, 'app.js'), 'utf8'));

// after load, main pushes these (in CI they land within the first second)
setTimeout(() => {
  console.log('--- firing main-side pushes: chats, data, web, settings ---');
  for (const ch of ['chats', 'data', 'web', 'settings']) {
    const payload = ch === 'chats' ? state.chats : ch === 'data' ? state.data : ch === 'web' ? state.web : settings;
    for (const cb of events[ch] || []) cb(JSON.parse(JSON.stringify(payload)));
  }
  console.log('--- pushes done; idling 4 s for heartbeats ---');
}, 400);
setTimeout(() => { console.log('HARNESS DONE'); process.exit(0); }, 6000);
