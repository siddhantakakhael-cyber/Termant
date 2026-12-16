// The marks over the screen while Skydive points at something (or says a short
// line). The window is click-through and never takes the focus; everything is
// gone again by itself.
let markTimer = null;
let clearTimer = null;

function stageClear() {
  const stage = document.getElementById('stage');
  if (markTimer) { clearTimeout(markTimer); markTimer = null; }
  if (clearTimer) { clearTimeout(clearTimer); clearTimer = null; }
  stage.innerHTML = '';
}

window.stageClear = stageClear;

window.stageMark = function (mark) {
  stageClear();
  const stage = document.getElementById('stage');
  if (!mark) return;
  const node = document.createElement('div');
  if (Number.isFinite(mark.x) && Number.isFinite(mark.y)) {
    node.className = 'mark-ring';
    node.style.left = mark.x + 'px';
    node.style.top = mark.y + 'px';
    const label = document.createElement('div');
    label.className = 'mark-label';
    label.textContent = mark.label || mark.say || '';
    if (!label.textContent) label.remove();
    else node.appendChild(label);
    stage.appendChild(node);
    // a ring shrinks in: it is seen, then it fades
    requestAnimationFrame(() => node.classList.add('on'));
  }
  if (mark.say && (!Number.isFinite(mark.x) || !mark.label)) {
    const say = document.createElement('div');
    say.className = 'mark-say';
    say.textContent = mark.say;
    stage.appendChild(say);
  }
  markTimer = setTimeout(() => {
    markTimer = null;
    stage.classList.add('fade');
    clearTimer = setTimeout(() => { stage.classList.remove('fade'); stageClear(); }, 450);
  }, mark.dur || 2600);
};
