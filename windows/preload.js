// The only door between the window's page and the main process.
const { contextBridge, ipcRenderer } = require('electron');

const EVENTS = ['chat', 'chats', 'data', 'install', 'installed', 'ring', 'ask', 'toast', 'shells', 'term:data', 'term:exit', 'voice', 'settings', 'web', 'chat-focus', 'live:open', 'live:state', 'live:user', 'live:termant', 'live:working', 'live:audio', 'live:done'];

contextBridge.exposeInMainWorld('termant', {
  call: async (name, argument) => {
    const result = await ipcRenderer.invoke(name, argument);
    if (!result.ok) throw new Error(result.error);
    return result.value;
  },
  on: (channel, listener) => {
    if (EVENTS.includes(channel)) ipcRenderer.on(channel, (event, value) => listener(value));
  },
  ping: () => ipcRenderer.send('bot-click'),
  move: (delta) => ipcRenderer.send('robot-move', delta),
  dragEnd: () => ipcRenderer.send('robot-dragend', { x: window.screenX, y: window.screenY }),
  walk: () => ipcRenderer.send('robot-walk'),
  menu: () => ipcRenderer.send('robot-menu'),
  send: (text) => ipcRenderer.send('quick:send', text),
  full: () => ipcRenderer.send('quick:full'),
  close: () => ipcRenderer.send('quick:close'),
  liveStart: () => ipcRenderer.send('live:start'),
  liveStop: () => ipcRenderer.send('live:stop'),
  liveAudio: (b64) => ipcRenderer.send('live:audio', b64),
  voice: () => ipcRenderer.send('quick:call'),
});
