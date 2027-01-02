# gvoice — Termant ki awaaz

Phone browser me chalta local voice-call tool: asli call ki tarah ring, pick up,
Gemini Live API se awaaz mein baat (audio in/out), mute, end, aur
"N minute baad call karo" schedule. Python stdlib only — koi dependency nahi.

## Files

| file | kaam |
|---|---|
| `server.py` | HTTP server (stdlib only), port 8765, default bind 127.0.0.1 |
| `index.html` | phone page — modes: `?call=1` (one-tap call), `?ring=1&t=STAMP&miss=60` (ring), `?idle=1` (quiet wait); `&embed=1` = app ke andar WebView me (close/busi `window.termant` se), `&autostart=1` = load par turant call |
| `build-memory.py` | `chat.txt` + `transcript.txt` se chhota `memory.txt` banata hai |
| `memory.txt` | voice ka context — server ka background thread har 120s refresh karta hai |

## Chalao

```
python3 server.py 8765
```

- **API key** — `~/.config/termant/gemini.key` (ek line me; 15s cache hoti hai)
- **Persona** (optional) — `~/.config/opencode/persona`
- Voice ko instruction milti hai: **BASE_RULES** (pehla word hamesha "Hello",
  Hinglish, chhote vaakya, AI mat bolo, bye par `end_call`) + persona +
  `memory.txt` + `chat.txt` tail + pichhli calls ka transcript tail
- Android app local `127.0.0.1:8765` se server kholta hai. Server mein API key aur
  phone controls hain; default se yeh LAN par available nahi hai.
- Standalone LAN use sirf trusted network par explicitly `GVOICE_HOST=0.0.0.0`
  ke saath opt in karein. Is mode mein server par authentication nahi hai: network
  ke doosre devices key aur controls tak pahunch sakte hain. Browser microphone
  ke liye secure context bhi zaroori hai; plain LAN HTTP par mic aksar nahi chalega.
- Model/voice badalna: `GVOICE_MODEL=... GVOICE_VOICE=... python3 server.py 8765`
- **Miss ka floor 5s hai** — `miss=2` bhi 5s bajega
- **Miss par auto-retry** — call miss ho gayi to 3 minute baad ring phir aata hai
  (`RETRY_AFTER_MISS_MIN`); **decline par retry nahi** (jo haath se mana diya,
  wahi hai)

## App ke andar (Android)

Call ab Chrome/app-switch ke bina **apne aap ke andar** hoti hai:

- Chat ke pill me **Call** button (mic aur send ke beech)
- Pehli baar mic permission maangta hai; uske baad turant
- Server **Ubuntu ke andar** chalta hai (`python3 /usr/local/lib/termant/gvoice/server.py 8765`),
  wake lock `termant:call` ke saath — phone sota to bhi line rehti hai
- Call screen ek alag **WebView activity** hai (ek hi WebView activity ki zindagi tak;
  resume par dobara nahi banta, warna call toot jayega). Page `/?call=1&embed=1&autostart=1`
  load karta hai — load hote hi call shuru
- **Incoming:** app `/state` har 600ms poll karta hai; ring aaya to wahi par jo
  screen hai uske upar `/?ring=1&t=..&miss=60&embed=1` — Pick up / Decline andar hi
- **End** (page me) ya **Back key** → wapas wahi panel jo call ke neeche tha
- `?embed=1` mode me page `window.termant.busy('in-call'/'idle')` bata deta hai
  (app isse jaanta hai ki andar live call hai) aur `window.termant.close()` se
  screen band karta hai
- **Screen button** (call screen par): model ko phone screen live jaati hai —
  app har ~1.4s ek frame deta hai (`window.termant.screen()` bridge se) aur
  page use `realtimeInput.video` se Gemini ko bhejta hai (1 fps); model ke
  `screen_tap/screen_swipe/screen_type/screen_key` tools yahi se hokar asli
  phone par chalte hain (`/tool` → `phone tap|swipe|type|key`). Screen
  **control ON** hona chahiye (Android 11+); frame ke pixel screen ke pixel
  par page khud map karta hai

### Known issues (andar ki call)

- **Pehli call slow ho sakti hai** — server tabhi shuru hota hai jab Call dabaya
  gaya (pehli baar tak ~20s ki wait)
- Background ring ka notification app ki running service aur Android notification
  permissions par depend karta hai.
- **Mic permission** Android aur local call WebView dono ko chahiye. Permission deny
  hone par call mic nahi sun paayegi; Android settings se permission de sakte hain.
- **Awaaz 24k PCM16 stream hai** — slow network par atakati hai; SSE nahi,
  isliye socket kabhi nahi atakta
- **Key zaroori hai** — `~/.config/termant/gemini.key` (Ubuntu ke andar ki HOME
  me); na ho to call screen "API key nahi mila" dikhata hai
- Model live model hona chahiye — default `gemini-3.1-flash-live-preview`

## Server routes (sab JSON)

| route | kaam |
|---|---|
| `/` | page |
| `/ping` | ok |
| `/config` | `{key, model, voice, instruction}` |
| `/state` | `{call, retry}` — page har 600ms poll karta hai (visibilitychange/focus par turant) |
| `/ring?t=STAMP&miss=60` | call shuru |
| `/claim?id=TAB&stamp=S` | sirf ek tab ring kare |
| `/pickup` · `/shown` | call lifecycle |
| `/missed` | page ne miss **dekh liya** — sirf missed confirm; retry timer ke saath rehta hai |
| `/declined` | user ne **Decline** dabaya — retry nahi, dobara nahi bajega |
| `/schedule?minutes=N` | N minute ke baad ring (N=1..1440) |
| `/cancel` | pending schedule + ringing band |
| `/back` | sirf call cycle khatam — scheduled retry chalta rehta hai |
| `/said?who=her|me&text=` | transcript append (POST) |

## Design traps (isliye aise likha hai)

- **SSE/EventSource nahi** — har 600ms `fetch` poll; sockets khatam nahi hote,
  baaki fetch atakte nahi
- **har response me `Content-Length`**
- **path normalise** — `//ping` bhi `/ping` jaisa chalta hai
- **`requestFullscreen` ka await nahi** (page me hua hi nahi)
- **audio unlock ke liye ek tap chahiye** (Chrome autoplay policy) —
  `?call=1` ka one-tap hi wo gesture hai; ring par "tap for sound" chip
- **background tab me timer throttle** — `visibilitychange`/`focus` par turant poll

## Bina API key ke test

```
node gvoice/tests/live.js  # repository root se mock protocol/lifecycle tests
python3 server.py 8765 &
curl -s localhost:8765/ping
curl -s 'localhost:8765/ring?t=1&miss=60'
curl -s localhost:8765/state
curl -s 'localhost:8765/said?who=me&text=testing'
```

Awaaz ke liye key daalo, phir `?call=1` par ek tap — model "Hello" se shuru karega,
"bye" bolne par call khud end ho jayegi.
