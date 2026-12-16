// What any page needs to take part in a live session: the microphone goes up
// to the main side as 16 kHz PCM, the voice comes back down as 24 kHz PCM and
// plays, and the state, the words, the marks and the screen frames of the
// session are handed to the page.
//
// Used by the call screen in the main window and by the Skydive bar.
(function () {
  const api = window.termant;

  function b64(bytes) {
    let bin = '';
    for (let i = 0; i < bytes.length; i += 0x8000) {
      bin += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
    }
    return btoa(bin);
  }

  /**
   * hooks: { onState(s), onUser(text), onTermant(text), onWork(command), onOutput(line),
   *          onMark(mark), onFrame(frame), onDone(reason), onMic(), onMicFail() }
   */
  window.LiveGlue = function (hooks) {
    let on = false;
    let audio = null; // { outCtx, nextEnd, inCtx, stream, proc }

    function stopAudio() {
      const a = audio;
      audio = null;
      if (!a) return;
      try { if (a.proc) { a.proc.onaudioprocess = null; a.proc.disconnect(); } } catch (e) { /* gone */ }
      try { if (a.stream) a.stream.getTracks().forEach((tr) => tr.stop()); } catch (e) { /* gone */ }
      try { if (a.inCtx) a.inCtx.close(); } catch (e) { /* gone */ }
      try { if (a.outCtx) a.outCtx.close(); } catch (e) { /* gone */ }
    }

    function play(b64pcm) {
      const a = audio;
      if (!a || !a.outCtx || !b64pcm) return;
      try {
        const bytes = Uint8Array.from(atob(b64pcm), (c) => c.charCodeAt(0));
        const n = bytes.length >> 1;
        if (!n) return;
        const f = new Float32Array(n);
        const view = new DataView(bytes.buffer);
        for (let i = 0; i < n; i++) f[i] = view.getInt16(i * 2, true) / 0x8000;
        const buf = a.outCtx.createBuffer(1, n, 24000);
        buf.copyToChannel(f, 0);
        const node = a.outCtx.createBufferSource();
        node.buffer = buf;
        node.connect(a.outCtx.destination);
        if (a.nextEnd < a.outCtx.currentTime) a.nextEnd = a.outCtx.currentTime;
        node.start(a.nextEnd);
        a.nextEnd += buf.duration;
      } catch (e) {
        // one lost chunk is a blip, not a wall
      }
    }

    function startAudio() {
      if (audio) return;
      let outCtx = null;
      try { outCtx = new AudioContext({ sampleRate: 24000 }); } catch (e) { /* no sound out: still listen */ }
      audio = { outCtx, nextEnd: 0 };
      if (outCtx && outCtx.state === 'suspended') outCtx.resume().catch(() => {});
      const askMic = (navigator.mediaDevices && navigator.mediaDevices.getUserMedia)
        ? navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true } })
        : Promise.reject(new Error('no microphone'));
      askMic.then((stream) => {
        if (!on || !audio) { try { stream.getTracks().forEach((t) => t.stop()); } catch (e) { /* gone */ } return; }
        const inCtx = new AudioContext({ sampleRate: 16000 });
        const src = inCtx.createMediaStreamSource(stream);
        const proc = inCtx.createScriptProcessor(1280, 1, 1); // 80 ms of 16 kHz
        const mute = inCtx.createGain();
        mute.gain.value = 0;
        proc.connect(mute);
        mute.connect(inCtx.destination);
        proc.onaudioprocess = (e) => {
          if (!on) return;
          const f = e.inputBuffer.getChannelData(0);
          const i16 = new Int16Array(f.length);
          for (let i = 0; i < f.length; i++) {
            const v = Math.max(-1, Math.min(1, f[i]));
            i16[i] = v < 0 ? v * 0x8000 : v * 0x7fff;
          }
          api.liveAudio(b64(new Uint8Array(i16.buffer)));
        };
        src.connect(proc);
        audio.inCtx = inCtx;
        audio.stream = stream;
        audio.proc = proc;
        if (hooks.onMic) hooks.onMic();
      }).catch(() => {
        if (on && hooks.onMicFail) hooks.onMicFail();
      });
    }

    api.on('live:state', (s) => { if (on && hooks.onState) hooks.onState(String(s || '')); });
    api.on('live:user', (text) => { if (on && text && hooks.onUser) hooks.onUser(String(text)); });
    api.on('live:termant', (text) => { if (on && text && hooks.onTermant) hooks.onTermant(String(text)); });
    api.on('live:working', (c) => { if (on && hooks.onWork) hooks.onWork(String(c || '')); });
    api.on('live:output', (l) => { if (on && hooks.onOutput) hooks.onOutput(String(l || '')); });
    api.on('live:mark', (m) => { if (on && hooks.onMark) hooks.onMark(m); });
    api.on('live:frame', (f) => { if (on && hooks.onFrame) hooks.onFrame(f); });
    api.on('live:audio', (b64s) => { if (on) play(b64s); });
    api.on('live:done', (reason) => {
      if (!on) return;
      on = false; // the session is over: a later open starts a fresh one
      stopAudio();
      if (hooks.onDone) hooks.onDone(String(reason || ''));
    });

    return {
      /** Is a session showing on this page? */
      isOn: () => on,
      /** Start one: the microphone and the speaker open, the main side connects. */
      open(skydive) {
        if (on) return;
        on = true;
        startAudio();
        api.liveStart(!!skydive);
      },
      /** The session ended (on its own or by the user): quiet everything, no word to the main side. */
      end() {
        on = false;
        stopAudio();
      },
      /** The user pressed stop: tell the main side, then quiet. */
      stop() {
        if (on) api.liveStop();
        on = false;
        stopAudio();
      },
      /** A line typed instead of spoken. */
      say(text) {
        const clean = String(text || '').trim();
        if (!clean) return;
        api.liveText(clean);
      },
    };
  };
})();
