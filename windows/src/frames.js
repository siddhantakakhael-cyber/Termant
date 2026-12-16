// Skydive's eyes: a living picture of the screen for the model.
//
// The Gemini Live API takes a screen frame as a JPEG on the same realtime
// stream as the microphone, about one a second (the API's video budget), and
// a fresh one right after every action. A picture is taken by the desktop
// capturer, cut down to 768 points on its long side (the size the API reads
// best), a ring is drawn where the mouse pointer is (so "that button" means
// the same to the model and to the user) and a picture that has not changed is
// not sent again.

const POINTER = { fill: 'rgba(255, 122, 69, 0.22)', stroke: '#ff7a45' };

/**
 * Where a point on the picture is on the real screen, and back.
 * info: { x, y, width, height } of the display in real pixels, picW/picH.
 */
function toReal(info, px, py) {
  return {
    x: Math.round(info.x + (px * info.width) / info.picW),
    y: Math.round(info.y + (py * info.height) / info.picH),
  };
}
function toPicture(info, rx, ry) {
  return {
    x: Math.round(((rx - info.x) * info.picW) / info.width),
    y: Math.round(((ry - info.y) * info.picH) / info.height),
  };
}

/** The size the picture is made at: the screen's real size, at most `longest` on its long side. */
function pictureSize(realW, realH, longest) {
  const limit = longest || 768;
  const ratio = Math.min(1, limit / Math.max(realW, realH));
  return { picW: Math.max(8, Math.round(realW * ratio)), picH: Math.max(8, Math.round(realH * ratio)) };
}

/** The screen as Electron describes it, as the numbers the picture is made from. */
function screenInfo(display, longest) {
  // display.bounds / display.size are in DIPs; scaleFactor makes them real pixels
  const scale = display.scaleFactor || 1;
  const width = Math.round(display.size.width * scale);
  const height = Math.round(display.size.height * scale);
  const { picW, picH } = pictureSize(width, height, longest);
  return {
    x: Math.round(display.bounds.x * scale), y: Math.round(display.bounds.y * scale),
    width, height, picW, picH,
  };
}

/**
 * The screen as { jpeg (Buffer), info }. null when the screen cannot be read.
 *
 * e: { screen, desktopCapturer, nativeImage, cursor(): {x,y} (real pixels) }
 * options: { longest (768), quality (62) }
 */
async function grab(e, options) {
  const o = options || {};
  const display = e.screen.getPrimaryDisplay();
  const info = screenInfo(display, o.longest);
  const sources = await e.desktopCapturer.getSources({
    types: ['screen'],
    thumbnailSize: { width: info.width, height: info.height },
    fetchWindowIcons: false,
  });
  const source = sources.find((s) => String(s.display_id) === String(display.id)) || sources[0];
  if (!source || !source.thumbnail || source.thumbnail.isEmpty()) return null;
  const nativeImage = e.nativeImage || require('electron').nativeImage;
  // the capturer hands back a picture at the screen's real size; cut it down to
  // what the model reads, and mark the pointer on it
  let img = source.thumbnail.resize({ width: info.picW, height: info.picH, quality: 'good' });
  const cursor = typeof e.cursor === 'function' ? e.cursor() : null;
  // The pointer ring is drawn into the bitmap itself, so it is part of the
  // JPEG: never a window over the user's screen.
  try {
    if (cursor && Number.isFinite(cursor.x) && Number.isFinite(cursor.y)) {
      const p = toPicture(info, cursor.x, cursor.y);
      if (p.x >= 0 && p.x < info.picW && p.y >= 0 && p.y < info.picH) {
        const buffer = img.toBitmap(); // BGRA, 4 bytes a pixel
        ring(buffer, info.picW, info.picH, p.x, p.y);
        img = nativeImage.createFromBitmap(buffer, { width: info.picW, height: info.picH, scaleFactor: 1 });
      }
    }
  } catch (err) {
    // no ring then; the picture itself is what matters
  }
  const jpeg = img.toJPEG(o.quality || 62);
  return { jpeg, info, at: Date.now() };
}

/** A ring (and a dot) drawn into a BGRA bitmap: where the pointer is. */
function ring(buf, w, h, cx, cy, radius) {
  const r = radius || Math.max(7, Math.round(w / 96));
  const thick = Math.max(2, Math.round(r / 3.2));
  for (let y = Math.max(0, cy - r - thick); y <= Math.min(h - 1, cy + r + thick); y++) {
    for (let x = Math.max(0, cx - r - thick); x <= Math.min(w - 1, cx + r + thick); x++) {
      const d = Math.hypot(x - cx, y - cy);
      let alpha = 0, red = 255, green = 122, blue = 69;
      if (d <= r + thick / 2 && d >= r - thick / 2) alpha = 0.95; // the ring
      else if (d <= thick * 0.7) { alpha = 0.95; red = 27; green = 13; blue = 5; } // the dot's core
      if (!alpha) continue;
      const i = (y * w + x) * 4;
      buf[i] = Math.round(buf[i] * (1 - alpha) + blue * alpha);
      buf[i + 1] = Math.round(buf[i + 1] * (1 - alpha) + green * alpha);
      buf[i + 2] = Math.round(buf[i + 2] * (1 - alpha) + red * alpha);
      buf[i + 3] = 255;
    }
  }
}

/**
 * The pacer: decides when a frame is worth sending.
 *
 *  - one a second while nothing happens (the API's video budget),
 *  - right after an action (a poke) as soon as the screen can show it, but at
 *    most `burst` poked frames in any `burstWindow` ms, and never two frames
 *    closer than `minGap` together.
 */
class Pacer {
  constructor(options) {
    const o = options || {};
    this.interval = o.interval || 1000;
    this.burst = o.burst || 3;
    this.burstWindow = o.burstWindow || 6000;
    this.poked = []; // when the frames sent after a poke went out
    this.lastAt = 0;
    this.forceNext = false;
  }

  /** Is a frame due now? */
  due(now, minGap) {
    const t = now == null ? Date.now() : now;
    this.poked = this.poked.filter((s) => t - s < this.burstWindow);
    if (this.forceNext) {
      return t - this.lastAt >= (minGap == null ? 100 : minGap) && this.poked.length < this.burst;
    }
    return t - this.lastAt >= this.interval;
  }

  /** A frame was just sent. */
  mark(now) {
    const t = now == null ? Date.now() : now;
    this.lastAt = t;
    if (this.forceNext) this.poked.push(t);
    this.forceNext = false;
  }

  /** Something happened on the PC: look again as soon as the screen can show it. */
  poke() {
    this.forceNext = true;
  }

  /** How long until a frame could be due (ms). */
  wait(now) {
    const t = now == null ? Date.now() : now;
    if (this.forceNext) {
      if (this.poked.length >= this.burst) {
        const oldest = this.poked[0] || t;
        return Math.max(120, this.burstWindow - (t - oldest));
      }
      return Math.max(120, 100 - (t - this.lastAt));
    }
    return Math.max(120, Math.min(1000, this.interval - (t - this.lastAt)));
  }
}

/**
 * The frame loop for one Skydive session. Every tick it asks the pacer; when a
 * frame is due and the screen looks different (or a poke said to look), it
 * takes the picture and hands it to `send(frame)`. One frame in flight at a
 * time: a slow capture never piles up.
 */
class FrameFeed {
  /**
   * options: { grab: async () => frame|null, send: async (frame) => bool, log, interval, burst, burstWindow }
   */
  constructor(options) {
    this.grab = options.grab;
    this.send = options.send;
    this.log = options.log || (() => {});
    this.pacer = new Pacer(options);
    this.timer = null;
    this.busy = false;
    this.running = false;
    this.frames = 0;
    this.failed = 0;
    this.lastKey = '';
  }

  start() {
    if (this.running) return;
    this.running = true;
    this.schedule(0);
  }

  stop() {
    this.running = false;
    if (this.timer) { clearTimeout(this.timer); this.timer = null; }
  }

  /** Something changed on the PC (an action ran, a window came forward). */
  poke() {
    this.pacer.poke();
    this.lastKey = ''; // the next picture is sent even if it looks the same
    if (this.running && !this.busy) this.schedule(60);
  }

  schedule(ms) {
    if (!this.running) return;
    if (this.timer) clearTimeout(this.timer);
    this.timer = setTimeout(() => { this.timer = null; this.tick(); }, Math.max(0, ms));
  }

  async tick() {
    if (!this.running) return;
    if (this.busy) { this.schedule(150); return; }
    const now = Date.now();
    if (!this.pacer.due(now)) { this.schedule(this.nextWait(now)); return; }
    this.busy = true;
    try {
      const frame = await this.grab();
      if (frame && frame.jpeg && frame.jpeg.length) {
        // a screen that has not changed: skip the resend, the model still sees the last picture
        const key = frame.jpeg.length + ':' + hash(frame.jpeg);
        if (key !== this.lastKey || this.pacer.forceNext) {
          const ok = await this.send(frame);
          if (ok) { this.frames++; this.pacer.mark(); this.lastKey = key; }
        } else {
          this.pacer.mark(); // nothing new to see: do not spend the second on it
        }
      } else {
        this.failed++;
      }
    } catch (e) {
      this.failed++;
      if (this.failed <= 2) this.log('skydive: frame failed: ' + ((e && e.message) || e));
    }
    this.busy = false;
    if (this.running) this.schedule(this.nextWait(Date.now()));
  }

  nextWait(now) {
    return this.pacer.wait(now);
  }
}

/** A quick fingerprint of a JPEG (FNV over a sample), only to notice an unchanged screen. */
function hash(buf) {
  let h = 0x811c9dc5;
  const step = Math.max(1, Math.floor(buf.length / 2048));
  for (let i = 0; i < buf.length; i += step) {
    h ^= buf[i];
    h = (h + ((h << 1) + (h << 4) + (h << 7) + (h << 8) + (h << 24))) >>> 0;
  }
  return h.toString(36);
}

module.exports = { grab, ring, Pacer, FrameFeed, hash, toReal, toPicture, pictureSize, screenInfo, POINTER };
