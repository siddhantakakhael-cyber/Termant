// A second thread in the selftest build: it pings the main thread and, when
// the main thread stops answering, it says so in the log. It is the only
// writer that still speaks when the main thread is frozen, so its word in the
// log is the difference between a frozen thread and a frozen disk.
const fs = require('fs');
const path = require('path');
const { parentPort, workerData } = require('worker_threads');

let lastPong = Date.now();
let spoke = false;
parentPort.on('message', (m) => { if (m === 'pong') lastPong = Date.now(); });
setInterval(() => {
  const stuckFor = Date.now() - lastPong;
  if (stuckFor > 25000) {
    if (!spoke) {
      spoke = true;
      try {
        const line = new Date().toISOString().slice(11, 19) + ' WATCHDOG: the main thread has not answered in ' + Math.round(stuckFor / 1000) + ' s' + '\n';
        fs.appendFileSync(path.join(workerData.dir, 'app.log'), line);
      } catch (e) { /* the log itself is gone, then */ }
    }
    // keep telling: a line every minute, so the log shows the freeze lasting
    try {
      if (Math.round(stuckFor / 1000) % 60 < 5) {
        fs.appendFileSync(path.join(workerData.dir, 'app.log'),
          new Date().toISOString().slice(11, 19) + ' WATCHDOG: still no answer from the main thread (' + Math.round(stuckFor / 1000) + ' s)' + '\n');
      }
    } catch (e) { /* whatever */ }
  }
  parentPort.postMessage('ping');
}, 5000).unref();
