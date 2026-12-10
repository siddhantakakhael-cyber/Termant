// The sounds the interface makes: short, soft, synthetic.
// Nothing is recorded or loaded — every sound is a few oscillators and a
// little filtered noise, made the moment it is wanted. The app can turn the
// lot off (Settings → Look → Sound effects); a PC without a sound device
// simply never hears any of it.
window.sfx = (function () {
  'use strict';
  let on = true;
  let ctx = null, noise = null;

  function ac() {
    try {
      if (!ctx) {
        const AC = window.AudioContext || window.webkitAudioContext;
        if (!AC) return null;
        ctx = new AC();
        noise = ctx.createBuffer(1, Math.floor(ctx.sampleRate * 0.5), ctx.sampleRate);
        const d = noise.getChannelData(0);
        for (let i = 0; i < d.length; i++) d[i] = Math.random() * 2 - 1;
      }
      if (ctx.state === 'suspended') ctx.resume().catch(() => {});
    } catch (e) {
      ctx = null;
    }
    return ctx;
  }

  // one oscillator, from freq0 to freq1 over dur seconds
  function tone(freq0, freq1, at, dur, type, gain) {
    const c = ac();
    if (!c) return;
    try {
      const t0 = c.currentTime + at;
      const o = c.createOscillator(), g = c.createGain();
      o.type = type;
      o.frequency.setValueAtTime(Math.max(30, freq0), t0);
      if (freq1 !== freq0) o.frequency.exponentialRampToValueAtTime(Math.max(30, freq1), t0 + dur);
      g.gain.setValueAtTime(0.0001, t0);
      g.gain.exponentialRampToValueAtTime(gain, t0 + 0.012);
      g.gain.exponentialRampToValueAtTime(0.0001, t0 + dur);
      o.connect(g).connect(c.destination);
      o.start(t0);
      o.stop(t0 + dur + 0.03);
    } catch (e) { /* no sound device: nothing */ }
  }

  // a breath of filtered noise, from f0 to f1 — the whooshes
  function whoosh(f0, f1, at, dur, gain) {
    const c = ac();
    if (!c || !noise) return;
    try {
      const t0 = c.currentTime + at;
      const src = c.createBufferSource();
      src.buffer = noise;
      const f = c.createBiquadFilter();
      f.type = 'bandpass';
      f.Q.value = 1.1;
      f.frequency.setValueAtTime(Math.max(60, f0), t0);
      f.frequency.exponentialRampToValueAtTime(Math.max(60, f1), t0 + dur);
      const g = c.createGain();
      g.gain.setValueAtTime(0.0001, t0);
      g.gain.exponentialRampToValueAtTime(gain, t0 + 0.03);
      g.gain.exponentialRampToValueAtTime(0.0001, t0 + dur);
      src.connect(f).connect(g).connect(c.destination);
      src.start(t0);
      src.stop(t0 + dur + 0.03);
    } catch (e) { /* no sound device: nothing */ }
  }

  const S = {
    // a hand on a control
    tick: () => tone(1500, 900, 0, 0.05, 'triangle', 0.035),
    // a message goes out
    send: () => { tone(320, 940, 0, 0.13, 'sine', 0.06); tone(640, 1880, 0.02, 0.1, 'sine', 0.018); },
    // an answer arrives
    receive: () => { tone(660, 660, 0, 0.09, 'sine', 0.05); tone(990, 990, 0.1, 0.12, 'sine', 0.05); },
    // a screen opens or closes
    open: () => whoosh(420, 2300, 0, 0.17, 0.05),
    close: () => whoosh(1900, 380, 0, 0.13, 0.04),
    // the work is done
    success: () => { tone(523, 523, 0, 0.09, 'triangle', 0.05); tone(784, 784, 0.09, 0.12, 'triangle', 0.05); },
    // something went wrong
    error: () => tone(200, 90, 0, 0.2, 'sine', 0.06),
    // the little robot sets off
    walk: () => { tone(520, 520, 0, 0.05, 'sine', 0.04); tone(700, 700, 0.07, 0.05, 'sine', 0.04); },
    // …and comes down
    land: () => tone(230, 150, 0, 0.12, 'sine', 0.05),
  };

  return {
    set on(v) { on = !!v; },
    get on() { return on; },
    // open the audio lane on the first real use, while a gesture is happening
    prime() { ac(); },
    play(name) {
      if (!on) return;
      const f = S[name];
      if (f) f();
    },
  };
})();
