// The Skydive bar: a small panel over the desktop that shows what Skydive hears
// and says, the newest look at the screen, and the command it is running. The
// marks themselves are drawn over the whole screen by the stage window.
(function () {
  'use strict';
  const api = window.termant;
  const $ = (id) => document.getElementById(id);
  const SFX = window.sfx || { play() {}, prime() {} };
  let lang = 'en';

  function t(key, value) {
    const table = (window.STRINGS && (window.STRINGS[lang] || window.STRINGS.en)) || {};
    const text = table[key] || (window.STRINGS.en && window.STRINGS.en[key]) || key;
    return value === undefined ? text : text.replace('%s', value);
  }

  function icon(name) {
    const NS = 'http://www.w3.org/2000/svg';
    const svg = document.createElementNS(NS, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('class', 'icon');
    svg.setAttribute('aria-hidden', 'true');
    const shape = window.ICONS[name] || window.ICONS.help;
    for (const d of shape.f) {
      const p = document.createElementNS(NS, 'path');
      p.setAttribute('d', d);
      p.setAttribute('class', 'fill');
      svg.appendChild(p);
    }
    for (const d of shape.s) {
      const p = document.createElementNS(NS, 'path');
      p.setAttribute('d', d);
      svg.appendChild(p);
    }
    return svg;
  }

  function setState(line, orb) {
    $('sky-state').textContent = line;
    $('sky-orb').className = 'sky-orb' + (orb ? ' ' + orb : '');
    document.body.dataset.state = orb || 'idle';
  }

  function addLine(id, text, append) {
    if (!text) return;
    const node = $(id);
    const now = node.textContent;
    node.textContent = (append && now && !now.endsWith(text)) ? now + ' ' + text : text;
  }

  const glue = window.LiveGlue({
    onState(state) {
      if (state.startsWith('trying:')) setState(t('call_connect') + ' ' + state.slice(7), '');
      else if (state.startsWith('fail:')) setState(state.slice(5), '');
      else if (state === 'live' || state === 'listening') setState(t('sky_listen'), 'talk');
      else if (state === 'speaking') setState(t('call_speak'), 'talk');
      else if (state === 'working') setState(t('call_work'), 'work');
      else if (state === 'connecting') setState(t('call_connect'), '');
    },
    onUser(text) { addLine('sky-user', text, true); },
    onTermant(text) { addLine('sky-termant', text, true); },
    onWork(command) { $('sky-work').textContent = '> ' + command; },
    onOutput(line) { $('sky-work').textContent = line; },
    onFrame(frame) {
      const img = $('sky-shot');
      if (img.getAttribute('src') !== frame) img.setAttribute('src', frame);
      $('sky-live').hidden = false;
    },
    onMic() { $('sky-work').textContent = ''; },
    onMicFail() { $('sky-work').textContent = t('call_mic_fail'); },
    onDone(reason) {
      if (reason === 'no-key') setState(t('call_nokey'), '');
      else if (String(reason).startsWith('quota')) setState(t('call_quota', reason.split(' ')[1] || '24h'), '');
      else if (String(reason).startsWith('error:')) setState(reason.slice(6), '');
      else setState(t('call_ended'), '');
    },
  });

  function begin() {
    SFX.play('sky');
    $('sky-user').textContent = '';
    $('sky-termant').textContent = '';
    $('sky-work').textContent = '';
    $('sky-live').hidden = true;
    setState(t('call_connect'), '');
    glue.open(true);
  }

  function finish() {
    SFX.play('close');
    glue.stop();
    setState(t('call_ended'), '');
  }

  api.on('live:open', (o) => {
    if (o && o.lang) lang = o.lang === 'hi' ? 'hi' : 'en';
    begin();
  });

  window.addEventListener('DOMContentLoaded', () => {
    $('sky-end').appendChild(icon('close'));
    $('sky-end').title = t('call_end');
    $('sky-end').setAttribute('aria-label', t('call_end'));
    $('sky-send').appendChild(icon('arrow_up'));
    $('sky-input').placeholder = t('sky_placeholder');
    $('sky-end').addEventListener('click', finish);
    $('sky-type').addEventListener('submit', (e) => {
      e.preventDefault();
      const text = $('sky-input').value.trim();
      if (!text) return;
      $('sky-input').value = '';
      glue.say(text);
      addLine('sky-user', text, true);
    });
    document.addEventListener('pointerdown', () => SFX.prime(), { once: true });
    document.addEventListener('keydown', (e) => { if (e.key === 'Escape') finish(); });
  });
})();
