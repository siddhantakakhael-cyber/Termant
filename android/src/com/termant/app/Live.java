package com.termant.app;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.SecureRandom;
import java.util.ArrayDeque;

import javax.net.SocketFactory;
import javax.net.ssl.SSLSocketFactory;

/**
 * A live voice call on the phone itself: the user talks, Termant talks back,
 * out loud, in the user's language. The whole call is audio; the words on the
 * screen are only the transcriptions.
 *
 * The connection is a WebSocket to the Gemini Live API. This class carries no
 * libraries: the handshake and the frames are the few rules of RFC 6455, the
 * JSON is Android's own, and the frame shapes are the same ones the PC's call
 * sends. Input is 16-bit PCM at 16 kHz, output at 24 kHz.
 */
final class Live {
    /** What the call tells the screen. */
    interface Listener {
        void onState(String state); // connecting | live | speaking

        /** A fragment of what the model heard, or of what it is saying. */
        void onUserLine(String text);

        void onTermantLine(String text);

        /** A problem while the call runs, like the microphone not opening. */
        void onProblem(String problem);

        /** While the call is dialing: which door is being tried, and why one fell. */
        void onDialing(String detail);

        /** The call is over. reason: no-key | quota | error: ... | ended. */
        void onDone(String reason);
    }

    private static final String HOST = "generativelanguage.googleapis.com";
    // The doors the call is served from, newest first (the PC tries the same three)
    private static final String[] PATHS = {
            "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent",
            "/v1beta/live/bidiGenerateContent",
            "/v1/live/bidiGenerateContent",
    };
    // The voices a key may open differ; try them in order, the richest first
    private static final String[] MODELS = {
            "models/gemini-2.5-flash-native-audio-preview-12-2025",
            "models/gemini-2.5-flash-preview-native-audio-dialog",
            "models/gemini-2.0-flash-live-001",
    };
    private static final String VOICE = "Puck";
    /** What the model is, while the call runs. */
    private static final String INSTRUCTION =
            "You are Termant, the personal assistant living on this Android phone, "
            + "in the Termant app. The user is talking to you out loud and you answer "
            + "out loud, in the user's language (often Hinglish, Hindi and English "
            + "mixed). Keep answers short: one to three sentences, unless the user "
            + "asks for more. You live on the phone; the longer work — programs, "
            + "files, the PC — happens in the same chat on the PC, and you can tell "
            + "them so. Never do anything destructive: no sending money, no accounts.";

    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object wire = new Object(); // the socket, while it is written
    private final Object setupLock = new Object();
    private volatile int doorGen; // a door's reader may end the call only while its door is the one
    // The notes that wait to be played. A plain deque with a lock: the
    // platform's boot classpath has no LinkedBlockingQueue to borrow.
    private final Object soundLock = new Object();
    private final ArrayDeque<byte[]> sound = new ArrayDeque<>();

    private volatile boolean running;
    private volatile boolean setupDone;
    private volatile boolean alive; // a door answered: this call is a real call
    private volatile String setupResult; // ok | quota | error: ... | door-silent
    private volatile String pendingReason = "";
    private Socket socket;
    private InputStream in;
    private OutputStream out;
    private AudioRecord record;
    private AudioTrack track;

    private Live(Listener listener) {
        this.listener = listener;
    }

    /** Starts the call on its own threads. The key is the user's Gemini key, the one saved for the models. */
    static Live start(Context context, Listener listener) {
        Live live = new Live(listener);
        String key = Config.keys(context).get("GOOGLE_GENERATIVE_AI_API_KEY");
        if (key == null || key.isEmpty()) {
            Log.i("Termant", "live: no key yet");
            mainPost(listener, () -> listener.onDone("no-key"));
            return live;
        }
        live.running = true;
        mainPost(listener, () -> listener.onState("connecting"));
        Log.i("Termant", "live: call started, " + (System.currentTimeMillis() / 1000));
        Thread doors = new Thread(() -> live.doors(context, key), "live-doors");
        doors.start();
        return live;
    }

    private static void mainPost(Listener listener, Runnable r) {
        new Handler(Looper.getMainLooper()).post(r);
    }

    boolean running() {
        return running;
    }

    /** Ends the call, from any thread. */
    void stop() {
        if (!running) return;
        running = false;
        pendingReason = "ended";
        final Socket door = socket;
        if (door != null) {
            // the close frame is a write on the wire: it may not happen on the
            // main thread, and the reader wakes the moment the door shuts
            new Thread(new Runnable() {
                @Override
                public void run() {
                    synchronized (wire) {
                        try { sendClose(); } catch (IOException e) { /* the door is already shut */ }
                        try { door.close(); } catch (IOException e) { /* the door is already shut */ }
                    }
                }
            }, "live-close").start();
        }
        releaseAudio();
    }

    // ------------------------------------------------------------ the doors

    /**
     * The call, door by door and model by model: a door that is shut moves to
     * the next one; a model that is refused moves to the next, the way the
     * PC's call does.
     */
    private void doors(Context context, String key) {
        try {
            String override = overrideUrl(context);
            if (override == null) {
                // A plain HTTPS knock first: if even that is refused, the answer
                // is the network, not the call (the PC's call knocks the same way)
                dialing("Checking the line to Gemini…");
                String knocked = preflight(key);
                if (knocked != null) {
                    done("error: " + knocked);
                    return;
                }
            }
            int voices = override != null ? 1 : MODELS.length;
            String lastRefusal = null;
            for (int mi = 0; mi < voices; mi++) {
                if (!running) return;
                String model = MODELS[mi];
                for (int di = 0; di < (override != null ? 1 : PATHS.length); di++) {
                    if (!running) return;
                    dialing("Connecting… (voice " + (mi + 1) + " of " + voices + ", door " + (di + 1) + ")");
                    String url = override != null ? override : "wss://" + HOST + PATHS[di];
                    String failed = tryDoor(url, model, key);
                    if (failed == null) return; // the call is live
                    if (failed.equals("closed")) { dialing("That door closed — trying the next…"); continue; }
                    if (failed.equals("quota")) { done("quota"); return; }
                    if (failed.startsWith("error:")) { done(failed); return; }
                    if (failed.startsWith("refused: ")) {
                        lastRefusal = failed;
                        dialing("Refused: " + oneLine(failed.substring(9)) + " — trying the next…");
                        continue;
                    }
                    break; // the model was refused: the next model
                }
            }
            done(lastRefusal != null ? "error: " + lastRefusal.substring(9) : "error: no door answered");
        } catch (Throwable t) {
            // the screen must not sit on "Connecting…" for ever, whatever happens
            done("error: " + oneLine(String.valueOf(t.getMessage())));
        }
    }

    /** The screen follows the dialing: what is being tried, and what just fell. */
    private void dialing(String detail) {
        Log.i("Termant", "live: " + oneLine(detail));
        mainPost(listener, () -> listener.onDialing(detail));
    }

    /**
     * The knock: a plain GET at Gemini with the key. null means "Gemini is
     * reachable, try the doors"; a word means the call is over, and this is
     * why.
     */
    private String preflight(String key) {
        java.net.HttpURLConnection conn = null;
        try {
            java.net.URL u = new java.net.URL("https://" + HOST + "/v1beta/models?key=" + key);
            conn = (java.net.HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(6_000);
            conn.setReadTimeout(6_000);
            int status = conn.getResponseCode();
            Log.i("Termant", "live: preflight, Gemini answered " + status);
            if (status == 400 || status == 401 || status == 403) {
                String body = "";
                try {
                    java.io.BufferedReader r = new java.io.BufferedReader(
                            new java.io.InputStreamReader(conn.getErrorStream(), "UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = r.readLine()) != null && sb.length() < 300) sb.append(line);
                    r.close();
                    body = sb.toString();
                } catch (IOException e) { /* the body is not the point */ }
                String msg = "";
                try {
                    msg = new JSONObject(body).getJSONObject("error").optString("message", "");
                } catch (Exception e) {
                    msg = body; // a bare line, or nothing
                }
                return oneLine(msg).isEmpty() ? "Gemini refused the key" : oneLine(msg);
            }
            return null;
        } catch (Exception e) {
            Log.i("Termant", "live: preflight: " + oneLine(String.valueOf(e.getMessage())));
            return "cannot reach Gemini (the network refuses the connection)";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * One door: the handshake, the setup, and the first answer.
     * Returns null when the call is live; "closed" when the door is shut;
     * the reason otherwise.
     */
    private String tryDoor(String url, String model, String key) {
        setupDone = false;
        setupResult = null;
        Log.i("Termant", "live: trying " + model + " at " + url);
        try {
            open(url, key);
        } catch (IOException e) {
            String why = oneLine(String.valueOf(e.getMessage()));
            closeQuiet();
            Log.i("Termant", "live: the door did not open: " + why);
            if (why.startsWith("the door refused: "))
                return "refused: " + why.substring("the door refused: ".length());
            return "closed";
        }
        // this door's own wire: a reader that misses its door must not keep
        // reading what becomes the next door's stream
        int gen = doorGen;
        InputStream stream = in;
        Socket door = socket;
        new Thread(() -> readLoop(gen, stream, door), "live-read").start();
        try {
            sendSetup(model);
            synchronized (setupLock) {
                long left = 12_000;
                while (setupResult == null && running) {
                    long step = Math.min(200, left);
                    try {
                        setupLock.wait(step);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    left -= step;
                    if (left <= 0) break;
                }
            }
            if (setupResult == null || setupResult.equals("door-silent")) {
                Log.i("Termant", "live: the door was silent");
                closeQuiet(); // this door is over; the next may try
                return "closed";
            }
            if (!setupDone) return setupResult;
            // the call is live: the mic goes up, and the voice comes down
            Log.i("Termant", "live: live, " + model + ", voice " + VOICE);
            alive = true;
            mainPost(listener, () -> listener.onState("live"));
            startAudio();
            return null;
        } catch (IOException e) {
            if (!running) return "closed";
            Log.i("Termant", "live: the wire went: " + oneLine(e.getMessage()));
            return "error: " + oneLine(e.getMessage());
        }
    }

    // ------------------------------------------------------------ the wire
    // The few rules of a WebSocket, without a library: the handshake, the
    // frames (masked to the server, plain from it), pings, the close.

    private void open(String url, String key) throws IOException {
        // The address is parsed by hand: the platform's java.net.URL knows
        // no "ws" protocol, and the handshake below needs no more than the
        // host, the port and the path.
        boolean ssl;
        String rest;
        if (url.startsWith("wss://")) {
            ssl = true;
            rest = url.substring("wss://".length());
        } else if (url.startsWith("ws://")) {
            ssl = false;
            rest = url.substring("ws://".length());
        } else {
            throw new IOException("not a WebSocket door: " + url);
        }
        int slash = rest.indexOf('/');
        String hostPort = slash < 0 ? rest : rest.substring(0, slash);
        String path = slash < 0 ? "/" : rest.substring(slash);
        String host = hostPort;
        int port = ssl ? 443 : 80;
        int colon = hostPort.lastIndexOf(':');
        if (colon > 0) {
            host = hostPort.substring(0, colon);
            try {
                port = Integer.parseInt(hostPort.substring(colon + 1));
            } catch (NumberFormatException e) {
                throw new IOException("the door's port is not a number: " + url);
            }
        }
        // the key also travels in the address, where the API accepts it
        if (key != null && !key.isEmpty() && host.contains("googleapis.com") && !path.contains("key="))
            path += (path.contains("?") ? "&" : "?") + "key=" + key;
        SocketFactory factory = ssl
                ? (SocketFactory) SSLSocketFactory.getDefault() : SocketFactory.getDefault();
        doorGen++;
        Socket s = factory.createSocket();
        s.connect(new InetSocketAddress(host, port), 12_000);
        s.setSoTimeout(12_000);
        byte[] secret = new byte[16];
        new SecureRandom().nextBytes(secret);
        // the key travels in the address as well, but the API expects it in
        // the header too, the way the PC's call sends it
        String request = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + (port == 443 || port == 80 ? "" : ":" + port) + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + Base64.encodeToString(secret, Base64.NO_WRAP) + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + (key != null && !key.isEmpty() ? "x-goog-api-key: " + key + "\r\n" : "")
                + "User-Agent: termant-phone/0.35\r\n"
                + "\r\n";
        OutputStream w = s.getOutputStream();
        w.write(request.getBytes("UTF-8"));
        w.flush();
        InputStream from = s.getInputStream();
        byte[] head = new byte[4096];
        int got = 0;
        long at = System.currentTimeMillis();
        while (!done4(head, got)) {
            if (got >= head.length) throw new IOException("the handshake was too long");
            int r = from.read(head, got, head.length - got);
            if (r < 0) throw new IOException("the handshake hung");
            got += r;
            if (System.currentTimeMillis() - at > 12_000) throw new IOException("the handshake hung");
        }
        int blank = indexOf4(head, got);
        if (blank < 0) throw new IOException("no handshake answer");
        String statusLine = new String(head, 0, firstLine(head, got), "UTF-8");
        if (!statusLine.contains("101")) {
            String body = new String(head, blank + 4, got - blank - 4, "UTF-8").trim();
            throw new IOException("the door refused: " + body.substring(0, Math.min(80, body.length())));
        }
        // the handshake is done: the call may be quiet for a long time, and a
        // quiet wire is not a dead one. Closing the socket still wakes the
        // reader, so no thread waits for ever.
        s.setSoTimeout(0);
        socket = s;
        in = from;
        out = w;
    }

    private static boolean done4(byte[] head, int got) {
        return got >= 4 && head[got - 4] == '\r' && head[got - 3] == '\n' && head[got - 2] == '\r' && head[got - 1] == '\n';
    }

    private static int indexOf4(byte[] head, int got) {
        for (int i = 3; i < got; i++)
            if (head[i - 3] == '\r' && head[i - 2] == '\n' && head[i - 1] == '\r' && head[i] == '\n') return i - 3;
        return -1;
    }

    private static int firstLine(byte[] head, int got) {
        for (int i = 0; i + 1 < got; i++)
            if (head[i] == '\r' && head[i + 1] == '\n') return i;
        return got;
    }

    private void sendSetup(String model) throws IOException {
        String text;
        try {
            JSONObject setup = new JSONObject();
            setup.put("model", model);
            JSONObject gen = new JSONObject();
            gen.put("responseModalities", new JSONArray().put("AUDIO"));
            JSONObject voice = new JSONObject();
            voice.put("voiceConfig", new JSONObject().put("prebuiltVoiceConfig", new JSONObject().put("voiceName", VOICE)));
            gen.put("speechConfig", voice);
            setup.put("generationConfig", gen);
            setup.put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", INSTRUCTION))));
            // listen with the server's own ear, and transcribe both sides for the screen
            setup.put("realtimeInputConfig", new JSONObject().put("automaticActivityDetection", new JSONObject()).put("transcription", new JSONObject()));
            setup.put("inputAudioTranscription", new JSONObject());
            setup.put("outputAudioTranscription", new JSONObject());
            // the wire format wraps the setup: {"setup": {…}}
            text = new JSONObject().put("setup", setup).toString();
        } catch (Exception e) {
            throw new IOException("the setup would not write: " + oneLine(e.getMessage()));
        }
        synchronized (wire) {
            sendText(text);
        }
        Log.i("Termant", "live: setup sent, " + text.length() + " letters");
    }

    /** What the user says arrives from the microphone, base64 16 kHz PCM16. */
    private void sendAudio(String base64) throws IOException {
        String text;
        try {
            JSONObject chunk = new JSONObject().put("mimeType", "audio/pcm;rate=16000").put("data", base64);
            text = new JSONObject().put("realtimeInput", new JSONObject().put("mediaChunks", new JSONArray().put(chunk))).toString();
        } catch (Exception e) {
            throw new IOException("the audio would not write: " + oneLine(e.getMessage()));
        }
        synchronized (wire) {
            sendText(text);
        }
    }

    private void sendText(String text) throws IOException {
        byte[] payload = text.getBytes("UTF-8");
        int n = payload.length;
        byte[] head = new byte[2 + (n < 126 ? 0 : n < 65536 ? 2 : 8) + 4];
        head[0] = (byte) 0x81; // finished, text
        head[1] = (byte) 0x80; // masked: every frame the client sends is
        int at = 2;
        if (n < 126) head[1] |= n;
        else if (n < 65536) {
            head[1] |= 126;
            head[at++] = (byte) (n >>> 8);
            head[at++] = (byte) n;
        } else {
            head[1] |= 127;
            for (int i = 7; i >= 0; i--) head[at++] = (byte) (n >>> (8 * i));
        }
        byte[] key = new byte[4];
        new SecureRandom().nextBytes(key);
        for (int i = 0; i < 4; i++) head[at++] = key[i];
        byte[] body = payload.clone();
        for (int i = 0; i < body.length; i++) body[i] ^= key[i & 3];
        out.write(head);
        out.write(body);
        out.flush();
    }

    private void sendClose() throws IOException {
        byte[] head = new byte[]{(byte) 0x88, (byte) 0x80, 0, 0, 0, 0, 0}; // masked, no body
        out.write(head);
        out.flush();
    }

    private void closeQuiet() {
        synchronized (wire) {
            if (socket != null) {
                try { socket.close(); } catch (IOException e) { /* the door is already shut */ }
            }
        }
        socket = null;
    }

    /**
     * One door's reader: it reads only its own stream, and may end the call
     * only if it was its door that made the call live. A reader whose door was
     * shut just wakes up.
     */
    private void readLoop(int gen, InputStream stream, Socket door) {
        try {
            while (running) {
                int b0 = stream.read();
                if (b0 < 0) break;
                int b1 = stream.read();
                int opcode = b0 & 0x0f;
                int n = b1 & 0x7f;
                if (n == 126) n = (stream.read() << 8) | stream.read();
                else if (n == 127) {
                    n = 0;
                    for (int i = 0; i < 8; i++) n = (n << 8) | stream.read();
                }
                boolean masked = (b1 & 0x80) != 0;
                byte[] mask = new byte[4];
                if (masked) for (int i = 0; i < 4; i++) mask[i] = (byte) stream.read();
                byte[] body = new byte[n];
                int got = 0;
                while (got < n) {
                    int r = stream.read(body, got, n - got);
                    if (r < 0) throw new IOException("the wire went quiet");
                    got += r;
                }
                if (masked) for (int i = 0; i < n; i++) body[i] ^= mask[i & 3];
                if (opcode == 0x8) {
                    Log.i("Termant", "live: the door closed the call");
                    break;
                } else if (opcode == 0x9) {
                    pong(door, body);
                } else if (opcode == 0x1 || opcode == 0x2) {
                    message(new String(body, "UTF-8"));
                }
            }
        } catch (IOException e) {
            if (running) Log.i("Termant", "live: the wire went: " + oneLine(e.getMessage()));
        } finally {
            if (gen == doorGen) {
                // a door that dies while the setup waits must not hold it for
                // the whole 12 seconds
                synchronized (setupLock) {
                    if (setupResult == null) {
                        setupResult = "door-silent";
                        setupLock.notifyAll();
                    }
                }
                if (running && alive) {
                    closeQuiet();
                    done(pendingReason.isEmpty() ? "ended" : pendingReason);
                }
            }
        }
    }

    /** A ping comes back as a pong, carrying the same few bytes. */
    private void pong(Socket door, byte[] payload) {
        if (payload.length > 125) return;
        synchronized (wire) {
            try {
                OutputStream to = door.getOutputStream();
                byte[] key = new byte[4];
                new SecureRandom().nextBytes(key);
                byte[] head = new byte[]{(byte) 0x8a, (byte) (0x80 | payload.length), key[0], key[1], key[2], key[3]};
                byte[] body = payload.clone();
                for (int i = 0; i < body.length; i++) body[i] ^= key[i & 3];
                to.write(head);
                if (body.length > 0) to.write(body);
                to.flush();
            } catch (IOException e) { /* the door is already shut */ }
        }
    }

    /** One message from the model. */
    private void message(String text) {
        JSONObject o;
        try {
            o = new JSONObject(text);
        } catch (Exception e) {
            Log.i("Termant", "live: not JSON: " + oneLine(text));
            return;
        }
        if (o.has("setupComplete")) {
            Log.i("Termant", "live: setup answered");
            synchronized (setupLock) {
                // both flags under the same lock, before the knock on the door:
                // a fast answer must not wake the waiter into seeing one without
                // the other
                setupDone = true;
                if (setupResult == null) {
                    setupResult = "ok";
                    setupLock.notifyAll();
                }
            }
            return;
        }
        if (o.has("setupError") || o.has("error")) {
            String msg = "";
            try {
                JSONObject err = o.has("setupError") ? o.getJSONObject("setupError") : o.getJSONObject("error");
                msg = err.optString("message", "");
            } catch (Exception e) { /* a bare error */ }
            boolean quota = classify(msg);
            Log.i("Termant", "live: refused: " + oneLine(msg));
            synchronized (setupLock) {
                if (setupResult == null) {
                    setupResult = quota ? "quota" : "error: " + oneLine(msg);
                    setupLock.notifyAll();
                }
            }
            if (setupDone) done(quota ? "quota" : "error: " + oneLine(msg));
            return;
        }
        JSONObject c = o.optJSONObject("serverContent");
        if (c == null) return;
        JSONObject turn = c.optJSONObject("modelTurn");
        JSONArray parts = turn == null ? null : turn.optJSONArray("parts");
        if (parts != null) {
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.optJSONObject(i);
                if (part == null) continue;
                JSONObject inline = part.optJSONObject("inlineData");
                if (inline != null && String.valueOf(inline.optString("mimeType")).startsWith("audio/pcm")) {
                    try {
                        pushSound(Base64.decode(inline.optString("data"), Base64.DEFAULT));
                    } catch (IllegalArgumentException e) { /* one lost note */ }
                }
                JSONObject said = part.optJSONObject("outputAudioTranscription");
                if (said != null && said.has("text")) {
                    String line = said.optString("text");
                    if (!line.isEmpty()) {
                        Log.i("Termant", "live: said " + oneLine(line));
                        mainPost(listener, () -> {
                            listener.onTermantLine(line);
                            listener.onState("speaking");
                        });
                    }
                }
            }
        }
        JSONObject heard = c.optJSONObject("inputTranscription");
        if (heard != null && heard.has("text")) {
            String line = heard.optString("text");
            if (!line.isEmpty()) {
                Log.i("Termant", "live: heard " + oneLine(line));
                mainPost(listener, () -> listener.onUserLine(line));
            }
        }
        if (c.optBoolean("turnComplete", false)) {
            mainPost(listener, () -> listener.onState("live"));
        }
    }

    // ------------------------------------------------------------ the audio

    /** The mic up at 16 kHz, and the voice down at 24 kHz. */
    private void startAudio() {
        try {
            int min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            record = new AudioRecord(MediaRecorder.AudioSource.MIC, 16000, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 4096) * 2);
            if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                record.release();
                record = null;
                Log.i("Termant", "live: the microphone did not open");
                mainPost(listener, () -> listener.onProblem("mic-fail"));
                return;
            }
            record.startRecording();
            new Thread(() -> {
                int chunk = 1280; // 80 ms of 16 kHz
                byte[] buf = new byte[chunk * 2];
                while (running) {
                    int got = record.read(buf, 0, buf.length);
                    if (got < 0) break;
                    if (got > 0 && setupDone) {
                        try {
                            byte[] up = new byte[got];
                            System.arraycopy(buf, 0, up, 0, got);
                            sendAudio(Base64.encodeToString(up, Base64.NO_WRAP));
                        } catch (IOException e) {
                            if (running) Log.i("Termant", "live: the mic could not go up: " + oneLine(e.getMessage()));
                            break;
                        }
                    }
                }
            }, "live-mic").start();
        } catch (Exception e) {
            Log.i("Termant", "live: the microphone did not open: " + oneLine(e.getMessage()));
            mainPost(listener, () -> listener.onProblem("mic-fail"));
            return;
        }
        try {
            int min = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            track = new AudioTrack(AudioManager.STREAM_MUSIC, 24000, AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 4096) * 2, AudioTrack.MODE_STREAM);
            track.play();
            new Thread(() -> {
                while (running || !soundEmpty()) {
                    byte[] note;
                    try {
                        note = pollSound(200);
                    } catch (InterruptedException e) {
                        break;
                    }
                    if (note == null) continue;
                    try {
                        int at = 0;
                        while (at < note.length) {
                            int wrote = track.write(note, at, note.length - at);
                            if (wrote <= 0) break; // a dead speaker: drop the note
                            at += wrote;
                        }
                    } catch (Exception e) { /* one lost note is a blip, not a wall */ }
                }
            }, "live-voice").start();
        } catch (Exception e) {
            Log.i("Termant", "live: the loudspeaker did not open: " + oneLine(e.getMessage()));
        }
    }

    /** Put a note on the queue and wake the player. */
    private void pushSound(byte[] note) {
        synchronized (soundLock) {
            sound.add(note);
            soundLock.notifyAll();
        }
    }

    /** Take a note, waiting up to timeoutMs for one to arrive. */
    private byte[] pollSound(long timeoutMs) throws InterruptedException {
        synchronized (soundLock) {
            long at = System.currentTimeMillis();
            while (sound.isEmpty()) {
                long left = timeoutMs - (System.currentTimeMillis() - at);
                if (left <= 0) return null;
                soundLock.wait(left);
            }
            return sound.poll();
        }
    }

    private boolean soundEmpty() {
        synchronized (soundLock) {
            return sound.isEmpty();
        }
    }

    private void releaseAudio() {
        if (record != null) {
            try { record.stop(); } catch (Exception e) { /* already gone */ }
            record.release();
            record = null;
        }
        if (track != null) {
            try { track.stop(); } catch (Exception e) { /* already gone */ }
            track.release();
            track = null;
        }
    }

    // ------------------------------------------------------------ the end

    /** The call is over, once: the screen is told, the mic and the voice go down. */
    private void done(String reason) {
        if (!running) return;
        running = false;
        Log.i("Termant", "live: ended " + reason);
        releaseAudio();
        closeQuiet();
        mainPost(listener, () -> listener.onDone(reason));
    }

    /** "quota" means the key is out of free calls for a while. */
    private static boolean classify(String message) {
        String m = String.valueOf(message == null ? "" : message).toLowerCase();
        return m.contains("429") || m.contains("quota")
                || m.contains("resource has been exhausted") || m.contains("resource_exhausted");
    }

    private static String oneLine(String s) {
        String t = String.valueOf(s == null ? "" : s).replace("\n", " ").replace("\r", " ").trim();
        while (t.contains("  ")) t = t.replace("  ", " ");
        return t.length() > 160 ? t.substring(0, 160) + "..." : t;
    }

    /**
     * A door the test may point the call at: a plain address in the app's
     * folder. Without it, the real doors only.
     */
    private static String overrideUrl(Context context) {
        try {
            File f = new File(context.getFilesDir(), "live-url.txt");
            if (f.isFile()) {
                byte[] all = new byte[(int) f.length()];
                FileInputStream from = new FileInputStream(f);
                try {
                    int got = 0;
                    while (got < all.length) {
                        int r = from.read(all, got, all.length - got);
                        if (r < 0) break;
                        got += r;
                    }
                } finally {
                    from.close();
                }
                String s = new String(all, "UTF-8").trim();
                if (s.startsWith("ws://") || s.startsWith("wss://")) return s;
            }
        } catch (Exception e) {
            // no door: the real ones
        }
        return null;
    }
}
