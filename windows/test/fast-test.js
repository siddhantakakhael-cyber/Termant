'use strict';
// The fast path, tested without Electron and without the internet: the
// question filter (what may take the fast road) and the streaming reader,
// the latter against a local server that speaks the model's wire.
const http = require('http');
const fast = require('../src/fast');

let failed = 0, count = 0;
const check = (name, ok, detail) => {
  count++;
  if (!ok) failed++;
  console.log((ok ? 'PASS ' : 'FAIL ') + name + (ok || detail === undefined ? '' : ' :: ' + String(detail).slice(0, 400)));
};

const H = '127.0.0.1';

(async () => {
  // ---------------------------------------------------------------- the filter
  check('a plain question is fast', fast.eligible('Hello, how are you?', [], 'auto'));
  check('a date question is fast', fast.eligible('Aaj ki date kya hai?', [], 'auto'));
  check('a remembered-name question is fast', fast.eligible('Kya mujhe mera naam yaad hai?', [], 'auto'));
  check('Hinglish chit-chat is fast', fast.eligible('bhai, kya haal hai?', [], 'auto'));
  check('a command is not fast', !fast.eligible('run: Get-Date', [], 'auto'));
  check('a pc line is not fast', !fast.eligible('pc open notepad', [], 'auto'));
  check('asking for a file is not fast', !fast.eligible('Is file ko padh ke batao kya hai', [], 'auto'));
  check('asking to make something is not fast', !fast.eligible('Ek excel banao jisme shopping list ho', [], 'auto'));
  check('asking to read a file is not fast', !fast.eligible('Notepad kholo', [], 'auto'));
  check('a long message is not fast', !fast.eligible('word '.repeat(60), [], 'auto'));
  check('an attached file is not fast', !fast.eligible('Yeh kya hai?', ['/x/y.png'], 'auto'));
  check('off never is fast', !fast.eligible('Hello?', [], 'off'));
  check('on is fast even for work words', fast.eligible('Kya haal hai?', [], 'on'));
  check('on still refuses a command line', !fast.eligible('run: echo hi', [], 'on'));

  // ---------------------------------------------------------------- the wire, against a local model
  // the model's stream is newline JSON objects, one word at a time; the
  // second line is split in the middle of its JSON so the reader must join it
  const server = http.createServer((req, res) => {
    let body = '';
    req.on('data', (d) => { body += d; });
    req.on('end', () => {
      let ok = false;
      try { ok = JSON.parse(body).generationConfig ? true : false; } catch (e) { ok = false; }
      if (req.url.includes('quota-test')) { res.writeHead(429, { 'content-type': 'application/json' }); res.end('{"error":{"message":"quota"}}'); return; }
      if (!ok) { res.writeHead(400); res.end('bad body'); return; }
      res.writeHead(200, { 'content-type': 'application/x-ndjson' });
      const l1 = '{"candidates":[{"content":{"parts":[{"text":"Nam"}]}}]}\n';
      const l2 = '{"candidates":[{"content":{"parts":[{"text":"aste"}]}}]}\n';
      res.write(l1);                                  // whole first line -> first word streams
      setTimeout(() => res.write(l2.slice(0, 30)), 20);   // second line, cut in the middle
      setTimeout(() => res.end(l2.slice(30)), 40);         // its other half
    });
  });
  await new Promise((r) => server.listen(0, H, r));
  const port = server.address().port;

  let streamed = [];
  const ok = await fast.answer({
    key: 'test-key',
    lang: 'en',
    userName: 'Siddhanta',
    host: H,
    port,
    history: [
      { user: true, text: 'What is 2 plus 2?' },
      { user: false, text: 'It is 4.' },
      { user: true, text: 'And 2 plus 3?' },
    ],
    onText: (t) => { streamed.push(t); },
  });
  check('the streamed answer arrives whole', ok === true && streamed[streamed.length - 1] === 'Namaste', streamed.join(' | '));
  check('the words arrive as they come', streamed.length >= 2 && streamed[0] === 'Nam' && streamed[0].length < streamed[streamed.length - 1].length, streamed.join(' | '));
  check('a cut JSON line is joined, not lost', streamed[streamed.length - 1] === 'Namaste', streamed.join(' | '));

  let quota;
  try {
    await fast.answer({ key: 'k', host: H, port, quota: true, history: [{ user: true, text: 'hi' }] });
  } catch (e) { quota = e.message; }
  check('quota says quota', quota === 'quota (429)', quota);

  check('no user turn is no answer', (await fast.answer({ key: 'k', host: H, port, history: [{ user: false, text: 'hi' }] })) === false);
  check('an empty history is no answer', (await fast.answer({ key: 'k', host: H, port, history: [] })) === false);

  server.close();
  console.log('RESULT: ' + (failed ? 'FAIL' : 'PASS') + ' (' + count + ' checks, ' + failed + ' failed)');
  process.exit(failed ? 1 : 0);
})().catch((e) => {
  console.error('ERROR', e);
  process.exit(1);
});
