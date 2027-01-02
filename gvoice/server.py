#!/usr/bin/env python3
"""gvoice — Termant ki awaaz. Local voice-call server (Python stdlib only).

Phone browser me chalta hai: ring, pick up, Gemini Live API se audio baat,
mute, end, "N minute baad call karo" schedule.

Chalao:
    python3 server.py 8765

Local ring:
    curl 'http://127.0.0.1:8765/ring?t=123&miss=60'

Default listener sirf loopback hai; optional GVOICE_HOST se bind badalta hai.

Key:      ~/.config/termant/gemini.key      (ek line)
Persona:  ~/.config/opencode/persona        (optional)
Model:    GVOICE_MODEL env (default gemini-3.1-flash-live-preview)
Voice:    GVOICE_VOICE env (default Puck)

Design notes (traps se bachne ke liye):
- SSE/EventSource nahi — page har 600ms fetch poll karta hai (sockets khatam
  na ho jaayein, baaki fetch atak na jaayein)
- har response me Content-Length
- path normalise hota hai (//ping -> /ping)
- background tab me timer throttle ho sakta hai; page visibilitychange/focus
  par turant poll karta hai
"""
import base64
import json
import os
import secrets
import shlex
import socket
import subprocess
import sys
import threading
import time
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DIR = os.path.dirname(os.path.abspath(__file__))
HOME = os.path.expanduser('~')
CFG = os.path.join(HOME, '.config', 'termant')
KEY_FILE = os.path.join(CFG, 'gemini.key')
PERSONA_FILE = os.path.join(HOME, '.config', 'opencode', 'persona')
MEMORY_FILE = os.path.join(DIR, 'memory.txt')
TRANSCRIPT_FILE = os.path.join(DIR, 'transcript.txt')
CALLS_FILE = os.path.join(DIR, 'calls.log')
BUILD_MEMORY = os.path.join(DIR, 'build-memory.py')
INDEX_FILE = os.path.join(DIR, 'index.html')
CHAT_CANDIDATES = (os.path.join(DIR, 'chat.txt'), os.path.join(CFG, 'chat.txt'))

MODEL = os.environ.get('GVOICE_MODEL', 'gemini-3.1-flash-live-preview')
VOICE = os.environ.get('GVOICE_VOICE', 'Puck')
# The words the app wants read aloud (the `Listen` button) come from the TTS model,
# not the live call.
TTS_MODEL = os.environ.get('GVOICE_TTS_MODEL', 'gemini-3.8-flash-lite-tts')

# The call's own key to the phone tools: fresh on every start of the server,
# handed to the page through /config. A stranger on the network has neither
# the page nor the token.
TOOL_TOKEN = secrets.token_hex(8)
# Which phone tools the call may run, by name (the `phone` command's own words).
# tap/swipe/type/key are the screen share's hands: the model taps what it sees.
TOOL_NAMES = ('sms', 'call', 'wa', 'wifi', 'volume', 'notifications', 'care', 'job',
              'tap', 'swipe', 'type', 'key')

# Ek chhooti gayi call itne minute baad dobara bajti hai (app ke andar incoming ke liye).
RETRY_AFTER_MISS_MIN = 3

BASE_RULES = """RULES:
- Call shuru hote hi pehla word hamesha "Hello" hona chahiye.
- Hinglish bolo — Hindi aur English mix, bilkul casual, jaise dost baat karta hai.
- Chhote vaakya bolo (4-8 shabd). Lambi speech mat do.
- Apne aap ko AI, robot, machine ya model mat kaho.
- Agar user "bye", "bai" ya "alvida" bole, to tool end_call call karo (pehle use chhota sa alvida bolo).
- Agar user kahe "N minute baad call karna hai" ya aisi koi baat, to tool schedule_call karo (minutes me number).
- Phone ya browser ka kaam sirf bolne se nahi hota. Action ka natak ya bina evidence "ho gaya" mat bolo.
  Tool ka result dekho; failure, permission ya uncertainty saaf batao. Tool attempt se completion prove nahi hoti.
  Jo cheez verify nahi kar sakte, use verified mat bolo; jo call ke tools nahi kar sakte, unke liye chat agent ko bhejo.
- Phone ke chhote kaam ke liye tool do_tool hai (name + args):
  "sms" (+91number, "message"), "call" (+91number — dialer khulta hai, user green dabata hai),
  "wa" (number ya naam, "message" — WhatsApp draft, user send dabata hai), "wifi" (on ya off),
  "volume" (0-100), "notifications" (screen ki notifications padho),
  "care" ("in 2h", "kya hua?" — baad me khud yaad karke poochhna), "job" ("task" — abhi kaam).
  SMS ya call se pehle user se ek line me poochh lo ("bhej doon?"); haan ke baad hi do_tool.
- Bada kaam — app/code/site banana, research, koi lambi baat — ke liye send_to_chat karo
  (request = poora kaam apne shabdon me). Wahan Termant ka agent hai jo terminal aur files
  ke saath kaam karta hai; jawab call me hi wapas aayega; user ko bolo kaam shuru ho gaya, baat aage badho.
- Naam ya facts ke liye neeche MEMORY / RECENT CHAT / PICHHLI CALLS padho; wahan na mile to pakka mat bolo, puchh lo."""

_lock = threading.Lock()
_call = None        # {'t','ringing','picked','shown','missed','cancelled','claim','started','miss'}
_retry = False      # scheduled call pending hai
_sched = None       # threading.Event — scheduled call ka cancel token
_key_cache = {'at': 0.0, 'val': ''}
_instr_cache = {'at': 0.0, 'val': ''}


def _now():
    return time.time()


def _int(s, d):
    try:
        return int(str(s).strip())
    except (TypeError, ValueError):
        return d


def read_key():
    """API key, 15s cache ke saath."""
    global _key_cache
    if _now() - _key_cache['at'] < 15:
        return _key_cache['val']
    val = ''
    try:
        with open(KEY_FILE, 'r', encoding='utf-8') as f:
            val = f.read().strip()
    except OSError:
        pass
    _key_cache['at'] = _now()
    _key_cache['val'] = val
    return val


_supertonic = None
_supertonic_tried = False


def _local_tts(text):
    """Supertonic on this machine: no key, no network, first audio fast.

    The model is loaded once and kept warm in memory. Steps stay low
    (default 4) so the first sentence is heard almost at once; raise
    GVOICE_TTS_STEPS for quality, lower it to 2 for raw speed.
    Returns WAV bytes, or None when the package/model is not installed.
    """
    global _supertonic, _supertonic_tried
    if _supertonic is None and not _supertonic_tried:
        _supertonic_tried = True
        try:
            from supertonic import TTS
            _supertonic = TTS()
        except Exception:
            _supertonic = None
    if _supertonic is None:
        return None
    steps = _int(os.environ.get('GVOICE_TTS_STEPS', '4'), 4)
    try:
        speed = float(os.environ.get('GVOICE_TTS_SPEED', '1.1'))
    except ValueError:
        speed = 1.1
    lang = os.environ.get('GVOICE_TTS_LANG', 'hi')
    wav, _duration = _supertonic.synthesize(
        text[:2000], lang=lang, total_steps=steps, speed=speed)
    if isinstance(wav, (bytes, bytearray)):
        return bytes(wav)
    # Some builds hand back a file path instead of bytes.
    with open(str(wav), 'rb') as f:
        return f.read()


def tts_audio(text):
    """The words as the line's own voice.

    Local Supertonic first (no Gemini key needed); Gemini TTS only as a
    fallback when the local model is absent and a key exists.
    """
    try:
        audio = _local_tts(text)
        if audio:
            return audio
    except Exception:
        pass  # fall through to the cloud voice
    key = read_key()
    if not key:
        raise RuntimeError('no api key')
    body = json.dumps({
        'contents': [{'role': 'user', 'parts': [{'text': text[:4000]}]}],
        'generationConfig': {
            'responseModalities': ['AUDIO'],
            'speechConfig': {'voiceConfig': {'prebuiltVoiceConfig': {'voiceName': VOICE}}},
        },
    }).encode('utf-8')
    url = 'https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent' % TTS_MODEL
    req = urllib.request.Request(url, data=body, method='POST', headers={
        'Content-Type': 'application/json',
        'x-goog-api-key': key,
    })
    with urllib.request.urlopen(req, timeout=60) as r:
        data = json.loads(r.read().decode('utf-8', 'replace'))
    for cand in data.get('candidates', []):
        for part in (cand.get('content') or {}).get('parts', []):
            inline = part.get('inlineData') or part.get('inline_data')
            if inline and inline.get('data'):
                return base64.b64decode(inline['data'])
    raise RuntimeError('the model gave no audio')


# Reply playback is separate from /tts (the existing phone-say path). Voice IDs
# are fixed here, not accepted from a page or user-provided text.
REPLY_VOICES = {
    'gf': ('Kore', 'warm, friendly and conversational'),
    'friday': ('Aoede', 'clear, composed and friendly'),
    'miss_minute': ('Kore', 'cheerful, warm and clear'),
    'lora': ('Kore', 'warm and conversational'),
    'secretary': ('Aoede', 'clear and professional'),
    'jarvis': ('Charon', 'calm, clear and composed'),
    'ultron': ('Charon', 'low, deliberate and slightly mechanical'),
    'mark2': ('Fenrir', 'confident and measured'),
    'sonic': ('Puck', 'energetic and upbeat'),
    'employee': ('Puck', 'helpful and professional'),
    'manager': ('Charon', 'steady and professional'),
    '': ('Puck', 'natural and conversational'),
}


def reply_tts_key():
    """Only the reply voice can fall back to the Google key in app Settings.

    Do not source the file: parse only the exact assignment that Config writes.
    The existing call and phone-say key paths are unchanged.
    """
    dedicated = read_key()
    if dedicated:
        return dedicated
    prefix = "export GOOGLE_GENERATIVE_AI_API_KEY='"
    try:
        with open(os.path.join(CFG, 'keys.env'), 'r', encoding='utf-8') as f:
            for raw in f:
                line = raw.strip()
                if line.startswith(prefix) and line.endswith("'"):
                    key = line[len(prefix):-1]
                    if key and "'" not in key and not any(ch.isspace() for ch in key):
                        return key
    except (OSError, UnicodeError):
        pass
    return ''


def reply_tts_audio(text, persona):
    """Generate only reply audio; never mutate the configured call/phone voice."""
    import io
    import wave
    key = reply_tts_key()
    if not key:
        raise RuntimeError('no api key')
    voice, tone = REPLY_VOICES.get(persona, REPLY_VOICES[''])
    body = json.dumps({
        'contents': [{'role': 'user', 'parts': [{'text':
            'Read the following text aloud in a %s tone. Do not say these instructions.\n\n%s' % (tone, text[:4000])}]}],
        'generationConfig': {
            'responseModalities': ['AUDIO'],
            'speechConfig': {'voiceConfig': {'prebuiltVoiceConfig': {'voiceName': voice}}},
        },
    }).encode('utf-8')
    url = 'https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent' % TTS_MODEL
    req = urllib.request.Request(url, data=body, method='POST', headers={
        'Content-Type': 'application/json', 'x-goog-api-key': key,
    })
    with urllib.request.urlopen(req, timeout=60) as r:
        data = json.loads(r.read().decode('utf-8', 'replace'))
    for cand in data.get('candidates', []):
        for part in (cand.get('content') or {}).get('parts', []):
            inline = part.get('inlineData') or part.get('inline_data')
            if not inline or not inline.get('data'):
                continue
            audio = base64.b64decode(inline['data'], validate=True)
            if not audio:
                continue
            if audio.startswith(b'RIFF'):
                return audio
            # Gemini returns mono 16-bit little-endian PCM at 24 kHz unless
            # explicitly labelled otherwise. Android MediaPlayer needs a WAV.
            mime = (inline.get('mimeType') or inline.get('mime_type') or '').lower()
            if not mime.startswith('audio/l16'):
                raise RuntimeError('unsupported audio format')
            rate = 24000
            for option in mime.split(';')[1:]:
                if option.strip().startswith('rate='):
                    rate = int(option.strip().split('=', 1)[1])
            if not 8000 <= rate <= 48000 or len(audio) % 2:
                raise RuntimeError('invalid audio format')
            out = io.BytesIO()
            with wave.open(out, 'wb') as wav:
                wav.setnchannels(1)
                wav.setsampwidth(2)
                wav.setframerate(rate)
                wav.writeframes(audio)
            return out.getvalue()
    raise RuntimeError('the model gave no audio')


def _text(path, n):
    try:
        with open(path, 'r', encoding='utf-8', errors='replace') as f:
            return f.read()[-n:]
    except OSError:
        return ''


def build_instruction():
    """BASE_RULES + persona + memory + chat tail + transcript tail (120s cache)."""
    global _instr_cache
    if _instr_cache['val'] and _now() - _instr_cache['at'] < 120:
        return _instr_cache['val']
    parts = [BASE_RULES]
    persona = _text(PERSONA_FILE, 2000).strip()
    if persona:
        parts.append('PERSONA (aisi aawaz bolo):\n' + persona)
    memory = _text(MEMORY_FILE, 2000).strip()
    if memory:
        parts.append('MEMORY:\n' + memory)
    chat = ''
    for cand in CHAT_CANDIDATES:
        chat = _text(cand, 1500).strip()
        if chat:
            break
    if chat:
        parts.append('RECENT CHAT (context):\n' + chat)
    calls = _text(CALLS_FILE, 600).strip()
    if calls:
        parts.append('CALL HISTORY (kisko kab, kitni baar, kitni der):\n' + calls)
    tr = _text(TRANSCRIPT_FILE, 2500).strip()
    if tr:
        parts.append('PICHHLI CALLS (kya kaha gaya):\n' + tr)
    val = '\n\n'.join(parts)
    _instr_cache['at'] = _now()
    _instr_cache['val'] = val
    return val


def refresh_memory():
    """build-memory.py chalao, instruction cache invalidate karo."""
    try:
        subprocess.run(
            [sys.executable or 'python3', BUILD_MEMORY],
            cwd=DIR, timeout=30,
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
        )
    except Exception:
        pass
    with _lock:
        _instr_cache['at'] = 0.0


def memory_thread():
    while True:
        refresh_memory()
        time.sleep(120)


def start_ring(stamp, miss=60, retry_after=RETRY_AFTER_MISS_MIN):
    global _call
    miss = max(5, _int(miss, 60))
    stamp = str(stamp or int(_now() * 1000))
    with _lock:
        _call = {'t': stamp, 'ringing': True, 'picked': False, 'shown': False,
                 'missed': False, 'declined': False, 'cancelled': False,
                 'claim': None, 'started': _now(), 'miss': miss, 'logged': False}
    def timer():
        time.sleep(miss)
        retried = False
        just_missed = False
        with _lock:
            c = _call
            if c and c['t'] == stamp and c['ringing'] and not c['picked'] and not c['declined']:
                c['ringing'] = False
                c['missed'] = True
                just_missed = True
                retried = retry_after > 0
        if just_missed:
            append_call('MISSED')
        # chhooti gayi (decline nahi ki) — baad me dobara bajana
        if retried:
            schedule_call(retry_after)
    threading.Thread(target=timer, daemon=True).start()


def schedule_call(minutes):
    global _retry, _sched
    minutes = max(1, min(1440, _int(minutes, 5)))
    with _lock:
        if _sched is not None:
            _sched.set()
        ev = threading.Event()
        _sched = ev
        _retry = True
    def work():
        try:
            if ev.wait(minutes * 60):
                return  # cancel ho gaya
            with _lock:
                _retry = False
            start_ring(int(_now() * 1000), 60)
        except Exception:
            pass
    threading.Thread(target=work, daemon=True).start()
    return minutes


def cancel_all():
    global _retry, _sched
    with _lock:
        if _sched is not None:
            _sched.set()
        _retry = False
        c = _call
        if c and c['ringing'] and not c['picked']:
            c['ringing'] = False
            c['cancelled'] = True


def end_cycle():
    """Call ka pura cycle khatam (End / back) — state saaf."""
    global _call
    with _lock:
        _call = None


def decline_call():
    """User ne Decline dabaya: call missed, aur retry khatam (book chala ho to)."""
    global _retry, _sched
    with _lock:
        if _sched is not None:
            _sched.set()
        _sched = None
        _retry = False
        c = _call
        if c and not c['picked']:
            c['ringing'] = False
            c['missed'] = True
            c['declined'] = True


def append_said(who, text):
    text = ' '.join((text or '').split())[:500]
    if not text:
        return
    line = '[%s] %s: %s\n' % (time.strftime('%Y-%m-%d %H:%M'), who.upper(), text)
    try:
        with open(TRANSCRIPT_FILE, 'a', encoding='utf-8') as f:
            f.write(line)
    except OSError:
        pass


def append_call(event, payload=''):
    """The call's own story, one line a session: the app's Calls tab reads it.
    Every line ends with the epoch; the middle word is the event's own:
      START <epoch>             the call was picked / began
      END <seconds> <epoch>     it ended, after so many seconds
      MISSED <epoch>            the ring went by
      OUT <number> <epoch>      the app dialed a number from the Contacts tab
    """
    try:
        line = event if payload == '' else '%s %s' % (event, payload)
        with open(CALLS_FILE, 'a', encoding='utf-8') as f:
            f.write('%s %d\n' % (line, int(_now())))
    except OSError:
        pass


def begin_call():
    """The call is really on: the page says so once, and the story gets its
    line (a one-tap call has no ring before it)."""
    global _call
    with _lock:
        c = _call
        if c is None:
            _call = {'t': str(int(_now() * 1000)), 'ringing': False, 'picked': True,
                     'shown': True, 'missed': False, 'declined': False, 'cancelled': False,
                     'claim': None, 'started': _now(), 'miss': 0, 'logged': True}
            started = True
        else:
            c['picked'] = True
            started = not c.get('logged')
            c['logged'] = True
    if started:
        append_call('START')


class Handler(BaseHTTPRequestHandler):
    server_version = 'gvoice/1'
    protocol_version = 'HTTP/1.0'  # Connection: close — half-open connections ka risk nahi

    def log_message(self, fmt, *args):
        # the call's story: who asked what, and when — the app keeps this log
        try:
            sys.stderr.write("[%.3f] %s\n" % (_now(), fmt % args))
            sys.stderr.flush()
        except Exception:
            pass

    # ---- helpers -------------------------------------------------------

    def _send(self, code, body, ctype='application/json; charset=utf-8'):
        if isinstance(body, str):
            body = body.encode('utf-8')
        self.send_response(code)
        self.send_header('Content-Type', ctype)
        self.send_header('Content-Length', str(len(body)))
        self.send_header('Cache-Control', 'no-store')
        self.end_headers()
        try:
            self.wfile.write(body)
        except OSError:
            pass

    def _json(self, obj, code=200):
        self._send(code, json.dumps(obj, ensure_ascii=False))

    @property
    def _path(self):
        p = urllib.parse.urlparse(self.path).path
        p = '/' + '/'.join(s for s in p.split('/') if s)
        return p or '/'

    @property
    def _qs(self):
        return urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)

    def _one(self, name, default=''):
        v = self._qs.get(name)
        return v[0] if v else default

    def _body_form(self, limit=8192):
        data = {}
        try:
            n = int(self.headers.get('Content-Length') or 0)
            if n:
                raw = self.rfile.read(min(n, limit)).decode('utf-8', 'replace')
                try:
                    j = json.loads(raw)
                    if isinstance(j, dict):
                        data = {str(k): str(v) for k, v in j.items()}
                except ValueError:
                    data = {k: v for k, v in urllib.parse.parse_qsl(raw)}
        except OSError:
            pass
        return data

    def _body_json(self):
        """The request body as real JSON (a tool's args keep their words whole)."""
        try:
            n = int(self.headers.get('Content-Length') or 0)
            if not n:
                return None
            raw = self.rfile.read(min(n, 8192)).decode('utf-8', 'replace')
            j = json.loads(raw)
            return j if isinstance(j, dict) else None
        except (OSError, ValueError):
            return None

    def _tool(self):
        """Run one of the phone's tools for the call. Token-gated: the page
        got the token from /config; a stranger has neither. The command is
        the `phone` word itself, so its own rules (the ask for an SMS in an
        unattended run) still stand."""
        body = self._body_json() or {}
        if body.get('token') != TOOL_TOKEN:
            return {'ok': 0, 'out': 'token nahi mila'}
        name = str(body.get('name') or '')
        args = body.get('args')
        if name not in TOOL_NAMES:
            return {'ok': 0, 'out': 'yeh tool nahi: ' + name}
        if isinstance(args, str):
            args = shlex.split(args)
        if not isinstance(args, list):
            return {'ok': 0, 'out': 'args nahi the'}
        args = [str(a) for a in args]
        if len(args) > 8 or any(len(a) > 500 for a in args):
            return {'ok': 0, 'out': 'bahut lamba tha'}
        try:
            r = subprocess.run(
                ['/usr/local/bin/phone', name] + args,
                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=30,
            )
            out = (r.stdout or b'').decode('utf-8', 'replace').strip()
            ok = r.returncode == 0
        except subprocess.TimeoutExpired:
            return {'ok': 0, 'out': 'kahin atak gaya (30s)'}
        except Exception as e:
            return {'ok': 0, 'out': str(e)[:200]}
        if not out:
            out = 'ok' if ok else 'nahi hua'
        return {'ok': 1 if ok else 0, 'out': out[:600]}

    # ---- routing -------------------------------------------------------

    def _route(self):
        p = self._path
        if p == '/':
            try:
                with open(INDEX_FILE, 'rb') as f:
                    self._send(200, f.read(), 'text/html; charset=utf-8')
            except OSError:
                self._json({'ok': 0, 'err': 'index.html missing'}, 500)
        elif p == '/ping':
            self._json({'ok': 1})
        elif p == '/config':
            self._json({'ok': 1, 'key': read_key(), 'model': MODEL, 'voice': VOICE,
                        'instruction': build_instruction(), 'tool_token': TOOL_TOKEN})
        elif p == '/tts':
            # The app's own words, read in the line's voice: POST the text, the audio comes back.
            form = self._body_form() if self.command == 'POST' else {}
            text = (form.get('text') or self._one('text', '')).strip()
            if not text:
                self._json({'ok': 0, 'err': 'no words'}, 400)
                return
            audio = tts_audio(text)
            self._send(200, audio, 'audio/wav')
        elif p == '/reply-tts':
            if self.command != 'POST':
                self._json({'ok': 0, 'err': 'POST required'}, 405)
                return
            if self.headers.get('X-Termant-Reply') != '1':
                self._json({'ok': 0, 'err': 'app request required'}, 403)
                return
            if _int(self.headers.get('Content-Length'), 0) > 65536:
                self._json({'ok': 0, 'err': 'request too large'}, 413)
                return
            form = self._body_form(65536)
            text = (form.get('text') or '').strip()
            persona = form.get('persona') or ''
            if not text or persona not in REPLY_VOICES:
                self._json({'ok': 0, 'err': 'invalid request'}, 400)
                return
            if not reply_tts_key():
                self._json({'ok': 0, 'err': 'no_gemini_key'}, 503)
                return
            self._send(200, reply_tts_audio(text, persona), 'audio/wav')
        elif p == '/state':
            with _lock:
                call = dict(_call) if _call else None
                retry = _retry
            self._json({'ok': 1, 'call': call, 'retry': retry})
        elif p == '/ring':
            start_ring(self._one('t'), _int(self._one('miss', '60'), 60))
            self._json({'ok': 1})
        elif p == '/claim':
            tab = self._one('id')
            stamp = self._one('stamp')
            with _lock:
                c = _call
                ok = bool(c and c['t'] == stamp and c['ringing'] and c['claim'] is None)
                if ok:
                    c['claim'] = tab
            self._json({'ok': 1 if ok else 0})
        elif p == '/pickup':
            with _lock:
                c = _call
                ok = bool(c and c['ringing'])
                if ok:
                    c['ringing'] = False
                    c['picked'] = True
            self._json({'ok': 1 if ok else 0})
        elif p == '/begin':
            begin_call()
            self._json({'ok': 1})
        elif p == '/tool':
            self._json(self._tool())
        elif p == '/shown':
            with _lock:
                if _call:
                    _call['shown'] = True
            self._json({'ok': 1})
        elif p == '/missed':
            # Page ne miss DEKHA — server ka timer miss hote hi yahi karta hai.
            # Yahan sirf ensure hota hai ki call missed hai; decline iska
            # matlab nahi, isliye retry wahi rehta hai jo timer ne book kiya.
            with _lock:
                c = _call
                if c and not c['picked']:
                    c['ringing'] = False
                    c['missed'] = True
            self._json({'ok': 1})
        elif p == '/declined':
            # User ne khud Decline dabaya — dobara bajana nahi chahiye
            decline_call()
            self._json({'ok': 1})
        elif p == '/schedule':
            schedule_call(self._one('minutes', '5'))
            self._json({'ok': 1})
        elif p == '/cancel':
            cancel_all()
            self._json({'ok': 1})
        elif p == '/back':
            with _lock:
                c = _call
                logged = bool(c and c.get('logged'))
                began = c.get('started', 0.0) if c else 0.0
            if logged:
                append_call('END', str(max(0, int(_now() - began))))
            end_cycle()
            self._json({'ok': 1})
        elif p == '/said':
            form = self._body_form() if self.command == 'POST' else {}
            who = (form.get('who') or self._one('who', 'her')).lower()
            text = form.get('text') or self._one('text', '')
            if who not in ('her', 'me'):
                who = 'her'
            append_said(who, text)
            self._json({'ok': 1})
        else:
            self._json({'ok': 0, 'err': 'not found'}, 404)

    def do_GET(self):
        try:
            self._route()
        except Exception as e:
            self._json({'ok': 0, 'err': str(e)}, 500)

    def do_POST(self):
        try:
            self._route()
        except Exception as e:
            self._json({'ok': 0, 'err': str(e)}, 500)


def lan_ips():
    ips = []
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            s.connect(('1.1.1.1', 80))
            ips.append(s.getsockname()[0])
        finally:
            s.close()
    except OSError:
        pass
    return ips


def main():
    port = _int(sys.argv[1], 8765) if len(sys.argv) > 1 else 8765
    threading.Thread(target=memory_thread, daemon=True).start()
    # /config contains the Gemini key and the page can control phone tools.
    # Never expose that unauthenticated interface on the LAN by default.
    host = os.environ.get('GVOICE_HOST', '127.0.0.1')
    httpd = ThreadingHTTPServer((host, port), Handler)
    httpd.daemon_threads = True
    base = 'http://%s:%d' % (host, port)
    print('gvoice ready — %s' % base, flush=True)
    print('  ?call=1  one-tap call | ?ring=1&t=<stamp>&miss=60  ring | ?idle=1  wait', flush=True)
    if os.path.exists(KEY_FILE):
        print('  key ok (%s)' % KEY_FILE, flush=True)
    else:
        print('  WARNING: API key nahi mila — %s me ek line me daalo' % KEY_FILE, flush=True)
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == '__main__':
    main()
