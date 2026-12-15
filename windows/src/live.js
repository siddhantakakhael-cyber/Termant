// A live voice call with Gemini, from the PC: the user talks, Termant talks back,
// and while they talk the model can run a command on this computer (the run tool),
// so work gets done out loud. The whole call is audio; the words on the screen are
// only the transcriptions.
//
// The connection is a WebSocket to the Gemini Live API. This process carries no
// libraries: the frame shapes are the same ones the phone's call uses, and they
// are few. Input is 16-bit PCM at 16 kHz, output at 24 kHz.

const fs = require('fs');
const path = require('path');
const os = require('os');
const { spawn } = require('child_process');

const HOST = 'generativelanguage.googleapis.com';
// The doors the call is served from, newest first (the phone tries the same three)
const PATHS = [
  '/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent',
  '/v1beta/live/bidiGenerateContent',
  '/v1/live/bidiGenerateContent',
];
// The voices a key may open differ; try them in order, the richest first
const MODELS = [
  'models/gemini-2.5-flash-native-audio-preview-12-2025',
  'models/gemini-2.5-flash-preview-native-audio-dialog',
  'models/gemini-2.0-flash-live-001',
];

/** What the model is, and what it may do, while the call runs. */
const INSTRUCTION =
  'You are Termant, the personal assistant living on this Windows PC. ' +
  'The user is talking to you out loud and you answer out loud, in the user\'s ' +
  'language (often Hinglish, Hindi and English mixed). Keep answers short: one ' +
  'to three sentences, unless the user asks for more. You can do real work while ' +
  'you talk: call the run tool with a single command line and it runs in PowerShell ' +
  'on this PC, in the working folder, with the pc kit commands (pc open, pc screen, ' +
  'pc type, pc key, pc click, pc say, pc notify, pc alarm, pc rule, pc note, pc skill, ' +
  'pc youtube, pc info ...) and ordinary PowerShell. When the result comes back, ' +
  'speak it in one or two sentences; if it failed, say why briefly. Never do ' +
  'anything destructive: no deleting the user\'s files, no sending money, no accounts.';

function oneLine(s) {
  let t = String(s == null ? '' : s).replace(/\n/g, ' ').replace(/\r/g, ' ').trim();
  while (t.includes('  ')) t = t.replace('  ', ' ');
  return t.length > 120 ? t.slice(0, 120) + '...' : t;
}

/** "quota" means the key is out of free calls for a while. */
function classify(message, code) {
  if (code === 429) return true;
  const m = String(message == null ? '' : message).toLowerCase();
  return m.includes('429') || m.includes('quota')
    || m.includes('resource has been exhausted') || m.includes('resource_exhausted');
}

class LiveCall {
  /**
   * options: { key, workspace, persona, send(file-safe) }
   * callbacks: onState, onUserLine, onTermantLine, onWorking, onAudio(base64 24 kHz), onDone(reason)
   */
  constructor(options) {
    this.key = options.key;
    this.workspace = options.workspace;
    this.persona = options.persona || '';
    this.onState = options.onState || (() => {});
    this.onUserLine = options.onUserLine || (() => {});
    this.onTermantLine = options.onTermantLine || (() => {});
    this.onWorking = options.onWorking || (() => {});
    this.onAudio = options.onAudio || (() => {});
    this.onDone = options.onDone || (() => {});
    this.voice = options.voice || 'Puck';
    this.running = false;
    this.finished = false;
    this.setupDone = false;
    this.ws = null;
    this.shell = null;       // the kept PowerShell
    this.shellRun = null;    // the command in it, if one is
    this.shellSeq = 0;
  }

  liveLog(line) {
    try {
      const safe = oneLine(line).replace(/'/g, '');
      fs.appendFileSync(path.join(this.workspace, '.termant-live.log'), safe + '\n');
    } catch (e) {
      // the folder is not there yet; the log waits
    }
  }

  /**
   * What the setup was refused: tell the door-trying loop, do not end the call.
   * reason is 'ok' or the failure text.
   */
  resolveSetup(reason) {
    if (this.setupResult !== undefined) return;
    this.setupResult = reason;
    const waiters = this.setupWaiters || [];
    this.setupWaiters = [];
    for (const w of waiters) w();
  }

  waitForSetup(timeoutMs) {
    // the answer may arrive before this wait begins: then it is already here
    if (this.setupResult !== undefined) return Promise.resolve(this.setupResult === 'ok');
    this.setupWaiters = this.setupWaiters || [];
    return new Promise((resolve) => {
      const timer = setTimeout(() => {
        this.setupWaiters = this.setupWaiters.filter((w) => w !== wake);
        resolve(this.setupResult === 'ok');
      }, timeoutMs);
      const wake = () => {
        clearTimeout(timer);
        resolve(this.setupResult === 'ok');
      };
      (this.setupWaiters || []).push(wake);
    });
  }

  start() {
    this.running = true;
    this.liveLog('==== call started, ' + Math.floor(Date.now() / 1000) + ' ====');
    (async () => {
      this.onState('connecting');
      // A plain HTTPS knock first: if even that is refused, the answer is the
      // network, not the call
      let preflightOk = false;
      try {
        const r = await fetch('https://' + HOST + '/v1beta/models?key=' + this.key, {
          signal: AbortSignal.timeout(6000),
          headers: { 'User-Agent': 'termant-pc/0.11' },
        });
        this.liveLog('preflight: reached Gemini, answered ' + r.status);
        preflightOk = true;
      } catch (e) {
        this.liveLog('preflight: ' + e.message);
      }
      if (!preflightOk) {
        this.finish('error: cannot reach Gemini (the network refuses the connection)');
        return;
      }
      let up = false;
      let last = 'could not reach Gemini';
      for (let d = 0; d < PATHS.length && !up; d++) {
        const url = 'wss://' + HOST + PATHS[d];
        this.liveLog('door: ' + PATHS[d]);
        let doorClosed = false;
        for (let m = 0; m < MODELS.length && !up && !doorClosed; m++) {
          this.onState('trying:door ' + (d + 1) + ' of ' + PATHS.length + ', ' + shortName(MODELS[m]));
          this.liveLog('setup: ' + MODELS[m]);
          try {
            await this.open(url);
            this.sendSetup(MODELS[m]);
            if (await this.waitForSetup(15000)) { up = true; break; }
            if (this.setupResult === 'quota') { this.finish('quota'); return; }
            this.closeSocket();
            last = this.setupResult == null ? 'Gemini did not answer' : this.setupResult;
            this.liveLog('door failed: ' + last);
            if (this.setupResult != null && !modelMissing(this.setupResult)) doorClosed = true;
          } catch (e) {
            this.closeSocket();
            last = e.message || String(e);
            this.liveLog('door error: ' + last);
            if (e && e.quota) { this.finish('quota'); return; }
            this.onState('fail:' + oneLine(last));
            doorClosed = true; // a refused handshake closes this door; the next one
          }
        }
      }
      if (!up) {
        this.finish('error: ' + oneLine(last));
        return;
      }
      this.setupDone = true;
      this.liveLog('live');
    })().catch((e) => this.finish('error: ' + oneLine(e.message)));
  }

  /** The first message of the call: who the model is, the voice, the run tool. */
  sendSetup(model) {
    const setup = {
      model,
      generationConfig: {
        responseModalities: ['AUDIO'],
        speechConfig: { voiceConfig: { prebuiltVoiceConfig: { voiceName: this.voice } } },
      },
      systemInstruction: { parts: [{ text: INSTRUCTION + (this.persona ? ' ' + this.persona : '') }] },
      // listen with the server's own ear, and transcribe both sides for the screen
      realtimeInputConfig: { automaticActivityDetection: {}, transcription: {} },
      inputAudioTranscription: {},
      outputAudioTranscription: {},
      tools: [{
        functionDeclarations: [{
          name: 'run',
          description: 'Run one command line in PowerShell on this PC, in the working folder, ' +
            'with the pc kit commands (pc open, pc screen, pc type, pc key, pc click, pc say, ' +
            'pc notify, pc alarm, pc rule, pc note, pc skill, pc youtube, pc info, ...) and ' +
            'ordinary PowerShell. Returns the output of the command.',
          parameters: {
            type: 'OBJECT',
            properties: { command: { type: 'STRING', description: 'The one command line to run' } },
            required: ['command'],
          },
        }],
      }],
    };
    this.sendText(JSON.stringify({ setup }));
  }

  open(url) {
    return new Promise((resolve, reject) => {
      // Node's WebSocket does not send the headers from its constructor, so
      // the key also travels in the address, where the API accepts it
      if (this.key && !/[?&]key=/.test(url)) url = url + (url.includes('?') ? '&' : '?') + 'key=' + encodeURIComponent(this.key);
      let settled = false;
      const fail = (e) => {
        if (settled) return;
        settled = true;
        clearTimeout(timer);
        reject(e);
      };
      // The handshake has a deadline: a server that is silent is a failed door
      const timer = setTimeout(() => fail(Object.assign(new Error('read timed out (no answer)'), { door: true })), 10000);
      const ws = new WebSocket(url, {
        headers: { 'x-goog-api-key': this.key, 'User-Agent': 'termant-pc/0.11' },
      });
      ws.binaryType = 'arraybuffer';
      ws.onopen = () => {
        if (settled) return;
        settled = true;
        clearTimeout(timer);
        this.ws = ws;
        resolve();
      };
      ws.onerror = (e) => {
        // the reason lands in onclose, as the server's words
        fail(Object.assign(new Error('the door refused the connection'), { door: true, reason: e && e.message }));
      };
      ws.onclose = (ev) => {
        if (this.ws === ws) this.ws = null;
        const code = ev && ev.code ? ev.code : 0;
        const body = (ev && ev.reason) || '';
        this.liveLog('closed: ' + code + ' ' + oneLine(body));
        if (!settled) {
          settled = true;
          clearTimeout(timer);
          if (classify(body, code)) fail(Object.assign(new Error('quota'), { quota: true }));
          else fail(Object.assign(new Error('code ' + code + ': ' + (body || 'no reason given')), { door: true }));
          return;
        }
        if (this.running && this.setupDone) this.finish(classify(body, code) ? 'quota'
          : 'error: the call was closed (' + oneLine(body || 'no reason') + ', code ' + code + ')');
        else if (!this.setupDone) this.resolveSetup(classify(body, code) ? 'quota'
          : 'error: ' + oneLine(body || 'the door closed'));
      };
      ws.onmessage = (ev) => this.handle(ev.data);
    });
  }

  /** A text frame, as the RFC asks of every client message. */
  sendText(text) {
    if (!this.ws || this.ws.readyState !== 1) throw new Error('not connected');
    this.ws.send(text);
  }

  /** What the user says arrives here from the microphone, base64 16 kHz PCM16. */
  pushAudio(b64) {
    if (!this.running || !this.setupDone) return;
    try {
      this.sendText(JSON.stringify({
        realtimeInput: {
          mediaChunks: [{ mimeType: 'audio/pcm;rate=16000', data: b64 }],
        },
      }));
    } catch (e) {
      // the socket went away; the close handler ends the call
    }
  }

  handle(data) {
    let text;
    try {
      text = typeof data === 'string' ? data : Buffer.from(data).toString('utf8');
    } catch (e) {
      return;
    }
    let o;
    try {
      o = JSON.parse(text);
    } catch (e) {
      return;
    }
    if (this.firstServerLogged !== true) {
      this.firstServerLogged = true;
      this.liveLog('first answer: ' + (text.length > 300 ? text.slice(0, 300) : text));
    }
    if (o.setupComplete) {
      this.liveLog('setupComplete');
      this.resolveSetup('ok');
      this.onState('live');
      return;
    }
    if (o.goAway) {
      this.closeSocket();
      if (this.setupDone) this.finish('ended');
      else this.resolveSetup('error: the call was not wanted');
      return;
    }
    if (o.setupError || o.error) {
      this.closeSocket();
      let msg = '';
      try {
        msg = (o.setupError || o.error).error.message;
      } catch (e) { /* shape differs */ }
      if (classify(msg, 0)) {
        if (this.setupDone) this.finish('quota');
        else this.resolveSetup('quota');
      } else if (this.setupDone) this.finish('error: ' + oneLine(msg));
      else this.resolveSetup('error: ' + oneLine(msg));
      return;
    }
    if (o.toolCall) {
      try {
        const calls = o.toolCall.functionCalls || [];
        for (const call of calls) {
          if (call.name !== 'run') continue;
          const command = (call.args && call.args.command) || '';
          if (!command) continue;
          const id = call.id || '';
          this.onState('working');
          this.onWorking(command);
          this.runCommand(command, id);
        }
      } catch (e) {
        // one bad message must not kill the call
      }
      return;
    }
    if (o.serverContent) {
      try {
        const sc = o.serverContent;
        if (sc.inputTranscription) this.onUserLine(sc.inputTranscription.text || '');
        if (sc.outputTranscription) this.onTermantLine(sc.outputTranscription.text || '');
        if (sc.modelTurn) {
          this.onState('speaking');
          const parts = sc.modelTurn.parts || [];
          for (const p of parts) {
            if (!p.inlineData) continue;
            if (!String(p.inlineData.mimeType).startsWith('audio/pcm')) continue;
            this.onAudio(p.inlineData.data); // base64 24 kHz PCM16
          }
        }
        if (sc.interrupted) this.onState('listening');
      } catch (e) {
        // one bad message must not kill the call
      }
      return;
    }
    // usageMetadata and the rest: nothing to do
  }

  /**
   * A PowerShell that stays open for the call: a fresh interpreter for every
   * command is half a second or more, and the model hears it as a pause.
   */
  openShell() {
    if (this.shell) return;
    const proc = spawn('powershell.exe', ['-NoProfile', '-NoLogo', '-ExecutionPolicy', 'Bypass'],
      { cwd: this.workspace, windowsHide: true, env: process.env });
    proc.stdout.setEncoding('utf8');
    proc.stderr.setEncoding('utf8');
    let buf = '';
    proc.stdout.on('data', (chunk) => {
      const run = this.shellRun;
      if (!run) return;
      buf += chunk.replace(/\r\n?/g, '\n');
      if (buf.length > 250000) { // a command that prints forever: cut it, keep the start
        const keep = buf.slice(0, 8000).trim();
        buf = '';
        this.killShell();
        run.finish('(output ran past what is kept) ' + keep);
        return;
      }
      const i = buf.indexOf(run.sent + '\n');
      if (i < 0) return;
      const text = buf.slice(0, i).trim();
      buf = '';
      run.finish(text);
    });
    proc.stderr.on('data', (chunk) => {
      if (this.shellRun) buf += chunk.replace(/\r\n?/g, '\n');
    });
    proc.stdin.on('error', () => {}); // a write into a just-gone shell must not throw
    proc.on('error', () => {});
    proc.on('exit', () => {
      this.shell = null;
      const run = this.shellRun;
      if (run) run.finish('(the shell closed while the command ran)');
    });
    this.shell = proc;
    this.liveLog('shell: open');
  }

  killShell() {
    const proc = this.shell;
    this.shell = null;
    const run = this.shellRun;
    this.shellRun = null;
    if (run) clearTimeout(run.timer); // its finish comes from the one who killed
    if (proc) { try { proc.kill(); } catch (e) { /* already gone */ } }
  }

  /** One command in the kept PowerShell, 90 seconds at most, 8 KB shown. */
  runCommand(command, id) {
    const done = (text) => {
      let resp = { name: 'run', response: { result: text } };
      if (id) resp.id = id;
      try {
        this.sendText(JSON.stringify({ toolResponse: { functionResponses: [resp] } }));
        this.onState('speaking');
      } catch (e) {
        this.finish('error: the call closed while the command ran');
      }
    };
    if (this.shellRun) {
      done('(the previous command is still running)');
      return;
    }
    this.openShell();
    const run = { sent: '__T_ANT_' + (++this.shellSeq) + '__', timer: null, done: false, finish: null };
    run.finish = (text) => {
      clearTimeout(run.timer);
      if (run.done) return; // only the first word counts
      run.done = true;
      if (this.shellRun === run) this.shellRun = null;
      let t = String(text || '').trim().slice(0, 8000);
      if (!t) t = '(done, nothing to show)';
      done(t);
    };
    run.timer = setTimeout(() => {
      if (this.shellRun !== run) return; // someone already finished it
      this.killShell();
      run.finish('(timed out after 90 seconds)');
    }, 90000);
    this.shellRun = run;
    try {
      // the sentinel is on the same line, so nothing can get ahead of it
      this.shell.stdin.write('cd ' + JSON.stringify(this.workspace) + ' ; ' + command + ' 2>&1; echo ' + run.sent + '\n');
    } catch (e) {
      this.killShell();
      run.finish('(the shell would not take the command)');
    }
  }

  stop() {
    if (!this.running) return;
    this.running = false;
    this.closeSocket();
    this.liveLog('done: stopped by the user');
    this.finish('ended');
  }

  closeSocket() {
    const ws = this.ws;
    this.ws = null;
    if (ws) {
      ws.onopen = null;
      ws.onerror = null;
      ws.onmessage = null;
      ws.onclose = null;
      try { ws.close(); } catch (e) { /* already gone */ }
    }
  }

  /** First reason wins; it is told to the screen. */
  finish(reason) {
    if (this.finished) return;
    this.finished = true;
    this.running = false;
    this.liveLog('done: ' + reason);
    this.killShell();
    this.closeSocket();
    this.onDone(reason);
  }
}

function shortName(model) {
  let m = model.slice(model.lastIndexOf('/') + 1);
  if (m.startsWith('gemini-')) m = m.slice(7);
  return m;
}

function modelMissing(reason) {
  const r = String(reason == null ? '' : reason).toLowerCase();
  return r.includes('not found') || r.includes('not_found')
    || r.includes('permission denied') || r.includes('permission_denied')
    || r.includes('403') || r.includes('404');
}

module.exports = { LiveCall };
