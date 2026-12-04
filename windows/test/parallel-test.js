'use strict';
// Two tasks at once: the agent's runs map, the per-task stop, and the shared
// server's event feed — whose conversations must not leak from one task to
// another. Tested without Electron and without OpenCode, against a local feed.
const path = require('path');
const os = require('os');
const fs = require('fs');
const http = require('http');
const cp = require('child_process');

// On Windows a task is stopped with taskkill, not child.kill: count both.
const taskkills = [];
cp.execFile = (cmd, args, opts, cb) => {
  if (typeof opts === 'function') cb = opts;
  if (String(cmd).toLowerCase().includes('taskkill')) taskkills.push((args || []).join(' '));
  if (cb) cb();
  return { on() {} };
};
const { Agent } = require('../src/agent.js');

let failed = 0, count = 0;
const check = (name, ok, detail) => {
  count++;
  if (!ok) failed++;
  console.log((ok ? 'PASS ' : 'FAIL ') + name + (ok || detail === undefined ? '' : ' :: ' + String(detail).slice(0, 400)));
};
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'termant-parallel-'));
  const agent = new Agent(dir, dir, () => ({}), null);

  const fakeChild = (pid) => ({ pid, kills: [], kill(sig) { this.kills.push(sig); return true; }, on() {} });
  const killed = (child) => child.kills.length + taskkills.filter((a) => a.includes(String(child.pid))).length;

  // ------------------------------------------------- two messages, two runs
  const a = fakeChild(101), b = fakeChild(102);
  agent.runs.set(a, { child: a, result: { stopped: false } });
  agent.runs.set(b, { child: b, result: { stopped: false } });
  check('two messages run at once', agent.runs.size === 2, String(agent.runs.size));

  agent.stop(a);
  check('stopping one task kills only its own child', killed(a) === 1 && killed(b) === 0, JSON.stringify([killed(a), killed(b)]));
  check('the other task keeps running', agent.runs.has(b) && !agent.runs.has(a));
  check('the stopped task is out of the map', !agent.runs.has(a));

  agent.stop(a);
  check('stopping a finished task again changes nothing', killed(b) === 0 && agent.runs.size === 1);

  agent.stop(b);
  check('the last stop leaves nothing running', agent.runs.size === 0 && killed(b) === 1);
  agent.stop();
  check('stopping with nothing running is a no-op', agent.runs.size === 0 && taskkills.length + a.kills.length + b.kills.length === 2);

  // ------------------------------- the shared feed: a conversation is not shared
  const subs = [];
  const server = http.createServer((req, res) => {
    res.writeHead(200, { 'content-type': 'text/event-stream' });
    subs.push(res);
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const kept = { url: 'http://127.0.0.1:' + server.address().port, password: 'pw' };
  const emit = (type, data) => { for (const r of subs) r.write('data: ' + JSON.stringify({ type, data }) + '\n\n'); };

  const seen = {};
  const follow = (name, session) => {
    const result = { session: session || '', text: '' };
    seen[name] = { events: [] };
    seen[name].unfollow = agent.follow(kept, result, (e) => seen[name].events.push(e.kind));
  };
  const step = (id, sessionID) => {
    emit('session.tool.input.started', { id: id + ':i', name: 'bash', sessionID });
    emit('session.tool.called', { id: id + ':i', input: { command: 'ls' }, sessionID });
  };

  // one task alone: the feed's conversation is its own, it may take it
  const childA = fakeChild(201);
  agent.runs.set(childA, { child: childA, result: {} });
  follow('alone', '');
  await wait(80);
  emit('session.execution.started', { sessionID: 'ses_alone' });
  step('t1', 'ses_alone');
  await wait(80);
  check('a task alone takes the feed conversation', seen.alone.events.includes('status'), JSON.stringify(seen.alone.events));

  // a second task starts: the feed cannot say whose new conversation is whose,
  // so it goes to neither (each takes its own id from its own output)
  const childB = fakeChild(202);
  agent.runs.set(childB, { child: childB, result: {} });
  follow('second', '');
  await wait(80);
  emit('session.execution.started', { sessionID: 'ses_two' });
  step('t2', 'ses_two');
  await wait(80);
  check('with two tasks, a feed conversation goes to neither', !seen.second.events.includes('status'), JSON.stringify(seen.second.events));
  check('the first task keeps only its own work', seen.alone.events.filter((k) => k === 'status').length === 1, JSON.stringify(seen.alone.events));

  // a known conversation (the chat already has one) is always its own
  const childC = fakeChild(203);
  agent.runs.set(childC, { child: childC, result: {} });
  follow('known', 'ses_known');
  await wait(80);
  step('t3', 'ses_known');
  await wait(80);
  check('a known conversation is never in doubt', seen.known.events.includes('status'), JSON.stringify(seen.known.events));

  for (const f of Object.values(seen)) if (f.unfollow) f.unfollow();
  for (const id of [childA, childB, childC]) agent.runs.delete(id);
  for (const r of subs) r.end();
  server.close();
  fs.rmSync(dir, { recursive: true, force: true });

  console.log('RESULT: ' + (failed ? 'FAIL (' + failed + ' of ' + count + ')' : 'PASS (' + count + ' checks, 0 failed)'));
  process.exit(failed ? 1 : 0);
})().catch((e) => {
  console.log('ERROR ' + (e && e.stack || e));
  process.exit(1);
});
