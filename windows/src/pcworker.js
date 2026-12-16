// The `pc` command, kept awake inside the app.
//
// A new PowerShell takes half a second or more just to start, and the Windows
// calls it needs (user32, the screen reader, the sound) are compiled again on
// every start. Skydive cannot wait for that between one click and the next:
// so the app keeps ONE PowerShell open (termant-pc.ps1 --serve) that takes a
// command per line and answers at once. The `pc` command, when the app runs,
// hands every call to this same worker through the bridge (see Try-Fast in
// termant-pc.ps1), so a `pc click` from the chat, from the agent or from
// Skydive is the same fast path.
//
// One at a time: commands that touch the mouse and the keyboard must not
// interleave with each other. Queued calls keep their order.

const fs = require('fs');
const path = require('path');
const { spawn } = require('child_process');

const READY = '__TERMANT_PC_READY__';
const DONE = '__TERMANT_PC_DONE__';
const ERR = '__TERMANT_PC_ERR__';

class PcWorker {
  /**
   * script: termant-pc.ps1. log: a line for the app's log. cwd: the working folder.
   */
  constructor(options) {
    this.script = options.script;
    // for the tests: a pretend worker; on Windows it is powershell.exe with the script
    this.exe = options.exe || 'powershell.exe';
    this.args = options.args || null;
    this.log = options.log || (() => {});
    this.cwd = options.cwd || (() => process.cwd());
    this.proc = null;
    this.ready = null; // Promise that resolves when the worker says it is there
    this.queue = Promise.resolve();
    this.current = null;
    this.buf = '';
    this.starts = 0;
  }

  /** Start it (once). Resolves when it can take commands; rejects when it cannot. */
  start() {
    if (this.ready) return this.ready;
    this.ready = new Promise((resolve, reject) => {
      let started = false;
      let proc;
      try {
        const argv = this.args || ['-NoProfile', '-NoLogo', '-ExecutionPolicy', 'Bypass', '-File', this.script, '--serve'];
        proc = spawn(this.exe, argv, { cwd: this.cwd(), windowsHide: true, env: process.env });
      } catch (e) {
        this.ready = null;
        reject(e);
        return;
      }
      this.proc = proc;
      this.starts++;
      proc.stdout.setEncoding('utf8');
      proc.stderr.setEncoding('utf8');
      let errText = '';
      proc.stderr.on('data', (chunk) => { if (!started) errText += chunk; });
      const timer = setTimeout(() => {
        if (started) return;
        try { proc.kill(); } catch (e) { /* gone */ }
        this.gone(proc);
        reject(new Error('the pc worker did not start in 20 s' + (errText ? ': ' + errText.trim().slice(0, 200) : '')));
      }, 20000);
      proc.stdout.on('data', (chunk) => {
        this.buf += chunk.replace(/\r\n?/g, '\n');
        if (!started) {
          const i = this.buf.indexOf(READY + '\n');
          if (i < 0) return;
          started = true;
          clearTimeout(timer);
          this.buf = this.buf.slice(i + READY.length + 1);
          resolve();
        }
        this.drain(proc);
      });
      proc.on('error', (e) => {
        clearTimeout(timer);
        if (!started) { this.gone(proc); reject(e); }
      });
      proc.on('exit', () => {
        clearTimeout(timer);
        const wasStarted = started;
        this.gone(proc);
        if (!wasStarted) reject(new Error('the pc worker closed while starting' + (errText ? ': ' + errText.trim().slice(0, 200) : '')));
        else {
          const job = this.current;
          this.current = null;
          if (job) job.finish({ code: 1, out: '', err: 'the pc worker closed while the command ran' });
        }
      });
    });
    // A failed start can be tried again on the next call.
    this.ready.catch(() => { this.ready = null; });
    return this.ready;
  }

  gone(proc) {
    if (this.proc === proc) {
      this.proc = null;
      this.ready = null;
      this.buf = '';
    }
  }

  drain(proc) {
    if (this.proc !== proc) return;
    const job = this.current;
    if (!job) { this.buf = ''; return; }
    for (;;) {
      const i = this.buf.indexOf('\n');
      if (i < 0) break;
      const line = this.buf.slice(0, i);
      this.buf = this.buf.slice(i + 1);
      if (line.startsWith(DONE + ' ')) {
        const code = parseInt(line.slice(DONE.length + 1), 10) || 0;
        this.buf = '';
        this.current = null;
        job.finish({ code, out: job.out.join('\n').trim(), err: job.err.join('\n').trim() });
        return;
      }
      if (line.startsWith(ERR + ' ')) { job.err.push(line.slice(ERR.length + 1)); continue; }
      job.out.push(line);
      if (job.onLine && line.trim()) job.onLine(line);
      if (job.out.length > 4000) job.out.shift(); // a command that prints forever
    }
  }

  /**
   * Run one pc command: [..words]. Resolves { code, out, err } (never rejects
   * for a command that failed; only when the worker could not run at all).
   * onLine(line) hears the output as it comes; cwd is where it runs.
   */
  run(words, onLine, cwd) {
    const job = (resolve) => {
      const state = { code: 1, out: [], err: [], onLine: onLine || null, finish: resolve };
      if (!this.proc) {
        resolve({ code: 1, out: '', err: 'the pc worker is not running' });
        return;
      }
      this.current = state;
      state.timer = setTimeout(() => {
        if (this.current !== state) return;
        this.current = null;
        const proc = this.proc;
        if (proc) { try { proc.kill(); } catch (e) { /* gone */ } }
        this.gone(proc);
        resolve({ code: 1, out: state.out.join('\n').trim(), err: 'timed out after 600 seconds' });
      }, 600000);
      const finish = state.finish;
      state.finish = (r) => { clearTimeout(state.timer); finish(r); };
      const req = JSON.stringify({ w: words.map(String), cwd: cwd || this.cwd() });
      try {
        this.proc.stdin.write(req + '\n');
      } catch (e) {
        this.current = null;
        clearTimeout(state.timer);
        resolve({ code: 1, out: '', err: 'the pc worker would not take the command' });
      }
      return null;
    };
    this.queue = this.queue
      .then(() => this.start())
      .then(() => new Promise((resolve) => { job(resolve); }))
      .catch((e) => ({ code: 1, out: '', err: String((e && e.message) || e) }));
    return this.queue;
  }

  stop() {
    const proc = this.proc;
    this.proc = null;
    this.ready = null;
    this.current = null;
    if (proc) { try { proc.kill(); } catch (e) { /* already gone */ } }
  }
}

module.exports = { PcWorker, READY, DONE, ERR };
