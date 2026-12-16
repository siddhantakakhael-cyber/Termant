'use strict';
// Checks the live session (the voice call and Skydive) without Google and without
// Windows: a pretend server on this PC answers like the Gemini Live API, and the
// session is driven the way the app drives it. Also checks the screen-frame pacer
// and the kept `pc` worker (against a pretend worker program).
// Run:  node test/live-test.js
const fs = require('fs');
const os = require('os');
const path = require('path');
const http = require('http');
const crypto = require('crypto');
const { spawn } = require('child_process');

let failed = 0, count = 0;
const check = (name, ok, detail) => {
  count++;
  if (!ok) failed++;
  console.log((ok ? 'PASS ' : 'FAIL ') + name + (ok || detail === undefined ? '' : ' :: ' + String(detail).slice(0, 500)));
};
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const until = async (fn, ms) => {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    try { if (await fn()) return true; } catch (e) { /* not yet */ }
    await sleep(40);
  }
  return false;
};

/** A very small WebSocket server (RFC 6455, text frames only): enough to be a pretend Gemini. */
function fakeSocketServer(onConnect) {
  const server = http.createServer((req, res) => {
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end(JSON.stringify({ models: [] }));
  });
  server.on('upgrade', (req, socket) => {
    const key = req.headers['sec-websocket-key'];
    const accept = crypto.createHash('sha1').update(key + '258EAFA5-E914-47DA-95CA-C5AB0DC85B11').digest('base64');
    socket.write('HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n'
      + 'Sec-WebSocket-Accept: ' + accept + '\r\n\r\n');
    const conn = {
      url: req.url,
      headers: req.headers,
      send(obj) {
        const data = Buffer.from(typeof obj === 'string' ? obj : JSON.stringify(obj), 'utf8');
        let head;
        if (data.length < 126) head = Buffer.from([0x81, data.length]);
        else if (data.length < 65536) { head = Buffer.alloc(4); head[0] = 0x81; head[1] = 126; head.writeUInt16BE(data.length, 2); }
        else { head = Buffer.alloc(10); head[0] = 0x81; head[1] = 127; head.writeBigUInt64BE(BigInt(data.length), 2); }
        try { socket.write(Buffer.concat([head, data])); } catch (e) { /* gone */ }
      },
      close() { try { socket.end(); } catch (e) { /* gone */ } },
      onMessage: null,
    };
    let buf = Buffer.alloc(0);
    socket.on('data', (chunk) => {
      buf = Buffer.concat([buf, chunk]);
      for (;;) {
        if (buf.length < 2) return;
        const op = buf[0] & 0x0f;
        const masked = (buf[1] & 0x80) !== 0;
        let len = buf[1] & 0x7f, off = 2;
        if (len === 126) { if (buf.length < 4) return; len = buf.readUInt16BE(2); off = 4; }
        else if (len === 127) { if (buf.length < 10) return; len = Number(buf.readBigUInt64BE(2)); off = 10; }
        const maskOff = off;
        if (masked) off += 4;
        if (buf.length < off + len) return;
        let payload = buf.subarray(off, off + len);
        if (masked) {
          const mask = buf.subarray(maskOff, maskOff + 4);
          payload = Buffer.from(payload);
          for (let i = 0; i < payload.length; i++) payload[i] ^= mask[i % 4];
        }
        buf = buf.subarray(off + len);
        if (op === 1 && conn.onMessage) conn.onMessage(payload.toString('utf8'));
        else if (op === 8) { conn.close(); return; }
        else if (op === 9) { try { socket.write(Buffer.from([0x8a, 0])); } catch (e) { /* gone */ } }
      }
    });
    socket.on('error', () => {});
    onConnect(conn);
  });
  return new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve({ server, port: server.address().port })));
}

(async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'termant-live-'));
  const seen = [];
  let conn = null;
  const fake = await fakeSocketServer((c) => {
    conn = c;
    c.onMessage = (text) => {
      let o;
      try { o = JSON.parse(text); } catch (e) { return; }
      seen.push(o);
      if (o.setup) c.send({ setupComplete: {} });
      if (o.toolCall) return;
    };
  });
  process.env.TERMANT_LIVE_WS = 'ws://127.0.0.1:' + fake.port;
  process.env.TERMANT_LIVE_HTTP = 'http://127.0.0.1:' + fake.port;
  const liveMod = require('../src/live.js');

  // ---- the shapes, first (pure)
  const sky = liveMod.buildSetup({ model: 'models/gemini-3.8-live', voice: 'Puck', skydive: true, screenInfo: { realW: 1920, realH: 1080, picW: 768, picH: 432 } });
  check('the setup names the model and asks for audio only',
    sky.setup.model === 'models/gemini-3.8-live' && sky.setup.generationConfig.responseModalities.join() === 'AUDIO'
    && sky.setup.generationConfig.speechConfig.voiceConfig.prebuiltVoiceConfig.voiceName === 'Puck', JSON.stringify(sky).slice(0, 300));
  check('Skydive gets the screen tool and a sliding window; a call does not',
    sky.setup.tools[0].functionDeclarations.map((d) => d.name).join('|') === 'run|screen'
    && !!sky.setup.contextWindowCompression.slidingWindow
    && liveMod.buildSetup({ model: 'models/gemini-3.8-live', skydive: false }).setup.tools[0].functionDeclarations.length === 1, '');
  check('the realtime shapes are audio, video and text, and nothing else',
    JSON.stringify(liveMod.audioMessage('AA==')) === JSON.stringify({ realtimeInput: { audio: { mimeType: 'audio/pcm;rate=16000', data: 'AA==' } } })
    && JSON.stringify(liveMod.frameMessage('AA==')) === JSON.stringify({ realtimeInput: { video: { mimeType: 'image/jpeg', data: 'AA==' } } })
    && JSON.stringify(liveMod.textMessage('hi')) === JSON.stringify({ realtimeInput: { text: 'hi' } }), '');
  check('the models are tried newest first', liveMod.MODELS_SKY[0] === 'models/gemini-3.8-live' && liveMod.MODELS_CALL[0] === 'models/gemini-3.8-live', liveMod.MODELS_CALL.join(' '));

  // ---- the frames and the pacer
  const frames = require('../src/frames.js');
  const info = { x: 0, y: 0, width: 1920, height: 1080, picW: 768, picH: 432 };
  check('a picture point maps to the real screen and back',
    frames.toReal(info, 384, 216).x === 960 && frames.toPicture(info, 960, 540).x === 384, '');
  check('pictureSize keeps the long side under 768', frames.pictureSize(2560, 1440, 768).picW === 768 && frames.pictureSize(2560, 1440, 768).picH === 432, '');
  check('screenInfo makes real pixels of DIPs', frames.screenInfo({ bounds: { x: 0, y: 0, width: 1280, height: 720 }, size: { width: 1280, height: 720 }, scaleFactor: 1.5 }, 768).width === 1920, '');
  const pacer = new frames.Pacer({ interval: 1000, burst: 2, burstWindow: 6000 });
  check('the pacer sends one a second while idle', !pacer.due(0) && !pacer.due(999) && pacer.due(1000), '');
  pacer.mark(1000);
  check('the pacer sees a poke at once', (pacer.poke(), pacer.due(1100, 100) === true), '');
  pacer.mark(1100);
  pacer.poke();
  const oneMore = pacer.due(1300, 100);
  pacer.mark(1300);
  pacer.poke();
  check('the burst is capped', oneMore === true && pacer.due(1500, 100) === false && pacer.poked.length === 2, JSON.stringify(pacer.poked));
  const ringBuf = Buffer.alloc(60 * 60 * 4, 10);
  frames.ring(ringBuf, 60, 60, 30, 30, 12);
  check('the ring is painted into the bitmap', ringBuf.some((v, i) => i % 4 === 2 && v > 120) && ringBuf[0] === 10, '');
  const calls = [];
  const feed = new frames.FrameFeed({
    grab: async () => ({ jpeg: Buffer.from([1, 2, 3, Math.floor(Math.random() * 255)]), info }),
    send: async (f) => { calls.push(f); return true; },
    interval: 60, burst: 5, burstWindow: 500,
  });
  feed.start();
  await until(() => calls.length >= 2, 2000);
  feed.stop();
  check('the frame feed hands pictures to the session', calls.length >= 2, 'calls ' + calls.length);
  const sameFeed = new frames.FrameFeed({
    grab: async () => ({ jpeg: Buffer.from([9, 9, 9, 9]), info }),
    send: async () => { sameSends++; return true; },
    interval: 40, burst: 9, burstWindow: 500,
  });
  let sameSends = 0;
  sameFeed.start();
  await sleep(350);
  sameFeed.stop();
  check('an unchanged screen is not sent again', sameSends <= 2, 'sends ' + sameSends);

  // ---- a full Skydive session against the pretend server
  const events = { states: [], user: [], termant: [], working: [], output: [], marks: [], audio: [], done: [] };
  const call = new liveMod.LiveCall({
    key: 'test-key',
    workspace: dir,
    skydive: true,
    voice: 'Puck',
    screenInfo: { realW: 1920, realH: 1080, picW: 768, picH: 432 },
    pcRunner: async (command) => 'RAN ' + command,
    onState: (s) => events.states.push(s),
    onUserLine: (t) => events.user.push(t),
    onTermantLine: (t) => events.termant.push(t),
    onWorking: (c) => events.working.push(c),
    onOutput: (l) => events.output.push(l),
    onMark: (m) => events.marks.push(m),
    onAudio: (b) => events.audio.push(b),
    onDone: (r) => events.done.push(r),
  });
  call.start();
  check('a session reaches live', await until(() => events.states.includes('live'), 4000), JSON.stringify(events.states));
  check('the setup went up with the voice and the tools', !!seen[0] && !!seen[0].setup && seen[0].setup.model === 'models/gemini-3.8-live', JSON.stringify(seen[0]).slice(0, 200));
  check('the state said which door and model it was trying', events.states.some((s) => /^trying:door 1 of 3, 3\.8-live/.test(s)), JSON.stringify(events.states));

  // the microphone, a frame, and a line typed
  call.pushAudio(Buffer.from([1, 2, 4, 8]).toString('base64'));
  check('the microphone goes up as realtime audio',
    await until(() => seen.some((m) => m.realtimeInput && m.realtimeInput.audio), 2000), JSON.stringify(seen.slice(-1)).slice(0, 200));
  check('a frame goes up as realtime video', call.pushFrame(Buffer.from([7, 7, 7]).toString('base64')) === true
    && await until(() => seen.some((m) => m.realtimeInput && m.realtimeInput.video
      && m.realtimeInput.video.data === Buffer.from([7, 7, 7]).toString('base64') && m.realtimeInput.video.mimeType === 'image/jpeg'), 2000),
    JSON.stringify(seen.slice(-1)).slice(0, 200));
  call.pushText('type hello');
  check('a typed line goes up as realtime text', await until(() => seen.some((m) => m.realtimeInput && m.realtimeInput.text === 'type hello'), 2000),
    JSON.stringify(seen.slice(-1)).slice(0, 200));
  call.pushText('   ');
  await sleep(120);
  check('an empty typed line goes nowhere', !seen.some((m) => m.realtimeInput && m.realtimeInput.text === '   '), '');

  // the model talks, transcribes, and asks for tools
  conn.send({ serverContent: { inputTranscription: { text: 'open notepad' } } });
  conn.send({ serverContent: { outputTranscription: { text: 'Opening it' } } });
  conn.send({ serverContent: { modelTurn: { parts: [{ inlineData: { mimeType: 'audio/pcm;rate=24000', data: 'AAAA' } }] }, turnComplete: true } });
  conn.send({ toolCall: { functionCalls: [{ id: 'c1', name: 'run', args: { command: 'pc clipboard set hi' } }] } });
  check('what is heard and said is transcribed to the screen', await until(() => events.user.includes('open notepad') && events.termant.includes('Opening it') && events.audio.length === 1, 3000),
    JSON.stringify(events).slice(0, 300));
  check('the run tool went through the app\'s pc runner, not a shell', await until(() => events.working.includes('pc clipboard set hi'), 2000) && await until(() => seen.some((m) => m.toolResponse), 2000),
    JSON.stringify(seen.filter((m) => m.toolResponse)).slice(0, 300));
  const reply = seen.find((m) => m.toolResponse);
  check('the tool\'s answer is the runner\'s words', reply.toolResponse.functionResponses[0].id === 'c1'
    && reply.toolResponse.functionResponses[0].response.result === 'RAN pc clipboard set hi', JSON.stringify(reply).slice(0, 300));

  // the screen tool: a ring and a line
  conn.send({ toolCall: { functionCalls: [{ id: 's1', name: 'screen', args: { x: 384, y: 216, label: 'Save', say: 'There it is' } }] } });
  check('the screen tool shows a mark and is answered', await until(() => events.marks.length === 1, 2000)
    && events.marks[0].x === 384 && events.marks[0].label === 'Save' && events.marks[0].say === 'There it is'
    && seen.some((m) => m.toolResponse && m.toolResponse.functionResponses[0].name === 'screen'), JSON.stringify(events.marks));

  // an ordinary command: the kept shell answers it
  conn.send({ toolCall: { functionCalls: [{ id: 'c2', name: 'run', args: { command: 'echo hello-from-shell' } }] } });
  if (process.platform !== 'win32') {
    check('a plain command that cannot run here says so and does not hang the session',
      await until(() => seen.filter((m) => m.toolResponse).length >= 3, 6000), JSON.stringify(seen.filter((m) => m.toolResponse).map((m) => m.toolResponse)).slice(0, 300));
  }

  // resumption: the server says it is going away and the session comes back by itself
  const before = seen.length;
  conn.send({ sessionResumptionUpdate: { newHandle: 'handle-1', resumable: true } });
  conn.send({ goAway: { timeLeft: '10s' } });
  check('a goAway is answered with a fresh setup carrying the session handle',
    await until(() => seen.slice(before).some((m) => m.setup && m.setup.sessionResumption && m.setup.sessionResumption.handle === 'handle-1'), 5000),
    JSON.stringify(seen.slice(before)).slice(0, 300));
  check('the session is live again after the resume', await until(() => events.states.filter((s) => s === 'live').length >= 2, 4000), JSON.stringify(events.states));

  // the user ends it
  call.stop();
  check('stopping ends the session once, as ended', events.done.length === 1 && events.done[0] === 'ended', JSON.stringify(events.done));

  // a refused setup walks the doors and ends with the reason
  const seen2 = [];
  const refused2 = await fakeSocketServer((c) => {
    c.onMessage = (t) => {
      let o; try { o = JSON.parse(t); } catch (e) { return; }
      seen2.push(o);
      if (o.setup) { c.send({ error: { code: 404, message: 'models/x is not found for this key' } }); }
    };
  });
  process.env.TERMANT_LIVE_WS = 'ws://127.0.0.1:' + refused2.port;
  const events2 = { states: [], done: [] };
  const call2 = new liveMod.LiveCall({
    key: 'test-key', workspace: dir, skydive: true,
    onState: (s) => events2.states.push(s),
    onDone: (r) => events2.done.push(r),
  });
  call2.start();
  check('a model that is not there is left for the next one on the same door',
    await until(() => seen2.filter((m) => m.setup).length >= 2, 5000), JSON.stringify(events2.states).slice(0, 300));
  check('when every door refuses, the session ends with the reason', await until(() => events2.done.length === 1 && /not found/.test(events2.done[0]), 15000), JSON.stringify(events2));
  // the pretend server here says only "404 not found" in an error frame; the call must
  // pass that reason up (or, when the frame has no words, say plainly that the setup was refused)
  check('the reason of a refused setup is told', /not found|refused the setup/.test(events2.done[0] || ''), JSON.stringify(events2.done));
  refused2.server.close();

  // ---- the kept pc worker, with a pretend worker program (PowerShell is not here)
  const { PcWorker } = require('../src/pcworker.js');
  const workerScript = path.join(dir, 'fake-worker.js');
  fs.writeFileSync(workerScript, [
    "let buf = '';",
    "process.stdout.write('__TERMANT_PC_READY__\\n');",
    "process.stdin.setEncoding('utf8');",
    "process.stdin.on('data', (chunk) => {",
    "  buf += chunk;",
    "  let i;",
    "  while ((i = buf.indexOf('\\n')) >= 0) {",
    "    const line = buf.slice(0, i); buf = buf.slice(i + 1);",
    "    const req = JSON.parse(line);",
    "    if (req.w[0] === 'slow') { setTimeout(() => { process.stdout.write('slow done cwd=' + req.cwd + '\\n__TERMANT_PC_DONE__ 0\\n'); }, 6000); continue; }",
    "    if (req.w[0] === 'out') { process.stdout.write('first\\n'); setTimeout(() => process.stdout.write('second\\n__TERMANT_PC_DONE__ 0\\n'), 30); continue; }",
    "    if (req.w[0] === 'bad') { process.stdout.write('__TERMANT_PC_ERR__ pc: unknown command\\n__TERMANT_PC_DONE__ 1\\n'); continue; }",
    "    process.stdout.write('echo ' + req.w.slice(1).join(' ') + ' @ ' + req.cwd + '\\n__TERMANT_PC_DONE__ 0\\n');",
    "  }",
    "});",
  ].join('\n'));
  const worker = new PcWorker({ exe: process.execPath, args: [workerScript], script: workerScript, cwd: () => dir });
  const one = await worker.run(['click', '10', '20']);
  check('the worker runs a command and brings back what it printed', one.code === 0 && one.out === 'echo 10 20 @ ' + dir, JSON.stringify(one));
  const lines = [];
  const two = await worker.run(['out'], (l) => lines.push(l));
  check('the worker hands the lines over as they come', two.out === 'first\nsecond' && lines.join('|') === 'first|second', JSON.stringify([two, lines]));
  const bad = await worker.run(['bad']);
  check('a refused command comes back with code 1 and its words, and the worker stays up',
    bad.code === 1 && /unknown command/.test(bad.err) && worker.starts === 1, JSON.stringify(bad));
  const slowStart = Date.now();
  const order = [];
  const p1 = worker.run(['slow']).then((r) => order.push('slow:' + r.code));
  const p2 = worker.run(['click', '1', '1']).then((r) => order.push('after'));
  await Promise.all([p1, p2]);
  check('commands wait their turn in order (the mouse never interleaves)', order.join('|') === 'slow:0|after', JSON.stringify(order));
  check('the next command does not wait for a slow one once it is done', Date.now() - slowStart < 9000, '');
  const where = await worker.run(['pwd'], null, path.join(dir));
  check('a command can be run in another folder', where.out.includes(path.join(dir)) && where.code === 0, JSON.stringify(where));
  worker.stop();

  fake.server.close();
  console.log(failed ? ('FAILED ' + failed + ' of ' + count) : ('ALL PASS (' + count + ' checks)'));
  process.exit(failed ? 1 : 0);
})().catch((e) => {
  console.error('the test crashed:', e && e.stack || e);
  process.exit(2);
});
