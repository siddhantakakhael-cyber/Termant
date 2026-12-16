// The only door between the pages and the main process.
const { contextBridge, ipcRenderer } = require('electron');

const EVENTS = [
  'chat', 'chats', 'data', 'install', 'installed', 'ring', 'ask', 'toast', 'shells', 'term:data', 'term:exit',
  'voice', 'settings', 'web', 'chat-focus',
  // the voice call and Skydive
  'live:open', 'live:state', 'live:user', 'live:termant', 'live:working', 'live:output', 'live:audio', 'live:done',
  'live:mark', 'live:frame',
];

contextBridge.exposeInMainWorld('termant', {
  call: async (name, argument) => {
    const result = await ipcRenderer.invoke(name, argument);
    if (!result.ok) throw new Error(result.error);
    return result.value;
  },
  on: (channel, listener) => {
    if (EVENTS.includes(channel)) ipcRenderer.on(channel, (event, value) => listener(value));
  },
  liveStart: (skydive) => ipcRenderer.send('live:start', !!skydive),
  liveStop: () => ipcRenderer.send('live:stop'),
  liveAudio: (b64) => ipcRenderer.send('live:audio', b64),
  liveText: (text) => ipcRenderer.send('live:text', text),
  skydiveOpen: () => ipcRenderer.send('skydive:open'),
  callOpen: () => ipcRenderer.send('call:open'),
});
