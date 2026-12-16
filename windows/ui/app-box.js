// The corner pill: what Termant is doing right now, for how long, and the
// newest line the running command printed. It is filled by the main process
// (paintProgress -> progressUpdate) and does nothing by itself.
let boxData = null;
let boxTimer = null;

function boxString(name, fallback) {
  const lang = (boxData && boxData.lang) === 'hi' ? 'hi' : 'en';
  const table = (window.STRINGS && window.STRINGS[lang]) || (window.STRINGS && window.STRINGS.en) || {};
  return table[name] || fallback;
}

function boxRender() {
  const box = document.getElementById('box');
  if (!boxData || !boxData.activity || boxData.activity === 'idle') {
    box.hidden = true;
    return;
  }
  box.hidden = false;
  const what = boxString('act_' + boxData.activity, boxData.activity);
  document.getElementById('box-who').textContent = 'Termant';
  document.getElementById('box-what').textContent = what;
  document.getElementById('box-line').textContent = boxData.output || boxData.detail || '';
  const secs = boxData.startedAt ? Math.max(0, Math.round((Date.now() - boxData.startedAt) / 1000)) : 0;
  const mm = Math.floor(secs / 60);
  const ss = secs % 60;
  document.getElementById('box-time').textContent = mm ? mm + ':' + (ss < 10 ? '0' : '') + ss : secs + 's';
  document.body.dataset.activity = boxData.activity;
}

window.progressUpdate = function (data) {
  boxData = data;
  boxRender();
  if (!boxTimer) boxTimer = setInterval(boxRender, 1000);
};
window.addEventListener('DOMContentLoaded', boxRender);
