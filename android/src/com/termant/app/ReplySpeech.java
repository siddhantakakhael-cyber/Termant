package com.termant.app;

import android.content.Context;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;

/** Per-reply playback. This is separate from the phone-say /tts implementation. */
final class ReplySpeech {
    enum State { IDLE, PROCESSING, PLAYING, PAUSED }
    interface Listener { void replySpeechChanged(String error); }
    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WeakReference<Listener> listener = new WeakReference<>(null);
    private static Object owner;
    private static State state = State.IDLE;
    private static int generation;
    private static MediaPlayer player;
    private static File audio;

    private ReplySpeech() { }
    static void listen(Listener l) { synchronized (LOCK) { listener = new WeakReference<>(l); } }
    static void unlisten(Listener l) { synchronized (LOCK) { if (listener.get() == l) listener.clear(); } }
    static State state(Object message) { synchronized (LOCK) { return owner == message ? state : State.IDLE; } }
    static boolean active() { synchronized (LOCK) { return state == State.PROCESSING || state == State.PLAYING; } }
    static boolean holding() { synchronized (LOCK) { return state != State.IDLE; } }
    static boolean processing() { synchronized (LOCK) { return state == State.PROCESSING; } }

    private static void changed(final String error) {
        MAIN.post(new Runnable() { @Override public void run() {
            Listener l;
            boolean holding;
            synchronized (LOCK) { l = listener.get(); holding = state != State.IDLE; }
            TermService service = TermService.get();
            if (service != null) service.setReplyVoiceActive(holding || StreamingReplyVoice.active());
            if (l != null) l.replySpeechChanged(error);
        }});
    }

    private static void changedIfCurrent(final int ticket, final String message) {
        MAIN.post(new Runnable() { @Override public void run() {
            Listener l;
            synchronized (LOCK) { if (ticket != generation) return; l = listener.get(); }
            if (l != null) l.replySpeechChanged(message);
        }});
    }

    static void start(Context context, Object message, String text, String persona) {
        if (text == null || text.trim().isEmpty() || message == null) return;
        // Stops the old phone voice as well as a previous reply, without
        // changing the phone-say endpoint or its configured voice.
        Speak.stop();
        final Context app = context.getApplicationContext();
        final int ticket;
        synchronized (LOCK) {
            ticket = ++generation;
            owner = message;
            state = State.PROCESSING;
        }
        changed(null);
        new Thread(new Runnable() { @Override public void run() {
            File file = null;
            MediaPlayer mp = null;
            try {
                String words = clean(text);
                String selected = Persona.valid(persona);
                if (OfflineReplyModel.present(app)) {
                    try {
                        file = OfflineReplyVoice.synthesize(app, words, selected, new OfflineReplyVoice.Guard() {
                            @Override public boolean current() { synchronized (LOCK) { return ticket == generation; } }
                        });
                    } catch (Exception | LinkageError | OutOfMemoryError e) {
                        synchronized (LOCK) { if (ticket != generation) return; }
                        Log.w("Termant", "offline reply voice unavailable: " + e.getClass().getSimpleName());
                        changedIfCurrent(ticket, "offline_fallback");
                    }
                }
                if (file == null) {
                    try {
                        if (!Gvoice.of(app).ensureRunning()) throw new java.io.IOException("voice server unavailable");
                        synchronized (LOCK) { if (ticket != generation) return; }
                        file = download(app, words, selected);
                    } catch (Exception e) {
                        synchronized (LOCK) { if (ticket != generation) return; }
                        Log.i("Termant", "reply voice: using phone TTS (Gemini unavailable)");
                        changedIfCurrent(ticket, "phone_voice");
                        file = PhoneReplyVoice.synthesize(app, words, selected, new PhoneReplyVoice.Guard() {
                            @Override public boolean current() { synchronized (LOCK) { return ticket == generation; } }
                        });
                    }
                }
                synchronized (LOCK) { if (ticket != generation) return; }
                mp = new MediaPlayer();
                mp.setDataSource(app, Uri.fromFile(file));
                mp.prepare();
                synchronized (LOCK) {
                    if (ticket != generation) return;
                    player = mp;
                    audio = file;
                    try { mp.setPlaybackParams(new PlaybackParams().setSpeed(Config.ttsRate(app))); }
                    catch (Exception ignored) { }
                    mp.start();
                    state = State.PLAYING;
                }
                final MediaPlayer playing = mp;
                mp = null; file = null; // owned by the active playback now
                changed(null);
                watch(ticket, playing);
            } catch (Exception e) {
                Log.i("Termant", "reply voice unavailable: " + e.getClass().getSimpleName());
                fail(ticket);
            } finally {
                if (mp != null) try { mp.release(); } catch (Exception ignored) { }
                if (file != null) file.delete();
            }
        }}, "termant-reply-voice").start();
    }

    private static File download(Context context, String text, String persona) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(Gvoice.BASE + "/reply-tts").openConnection();
        File f = null;
        boolean success = false;
        try {
            c.setRequestMethod("POST"); c.setConnectTimeout(8000); c.setReadTimeout(65000); c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            c.setRequestProperty("X-Termant-Reply", "1");
            String form = "text=" + java.net.URLEncoder.encode(text, "UTF-8") + "&persona=" + java.net.URLEncoder.encode(persona, "UTF-8");
            try (java.io.OutputStream out = c.getOutputStream()) { out.write(form.getBytes("UTF-8")); }
            if (c.getResponseCode() != 200) throw new java.io.IOException("voice request failed");
            f = File.createTempFile("reply-voice-", ".wav", context.getCacheDir());
            int total = 0, n;
            try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(f)) {
                byte[] buf = new byte[16384];
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > 20 * 1024 * 1024) throw new java.io.IOException("voice too large");
                    out.write(buf, 0, n);
                }
            }
            if (total == 0) throw new java.io.IOException("empty voice");
            success = true;
            return f;
        } finally {
            c.disconnect();
            if (!success && f != null) f.delete();
        }
    }

    static void toggle(Object message) {
        boolean failed = false;
        synchronized (LOCK) {
            if (owner != message || player == null) return;
            try {
                if (state == State.PLAYING) { player.pause(); state = State.PAUSED; }
                else if (state == State.PAUSED) { player.start(); state = State.PLAYING; }
                else return;
            } catch (Exception e) { failed = true; }
        }
        if (failed) { stop(); changed("playback"); } else changed(null);
    }

    static void stop() { stopTicket(-1); }

    private static boolean stopTicket(int ticket) {
        MediaPlayer mp;
        File f;
        boolean was;
        synchronized (LOCK) {
            if (ticket >= 0 && ticket != generation) return false;
            ++generation;
            was = state != State.IDLE;
            state = State.IDLE; owner = null;
            mp = player; player = null;
            f = audio; audio = null;
        }
        if (mp != null) try { mp.release(); } catch (Exception ignored) { }
        if (f != null) f.delete();
        if (was) changed(null);
        return true;
    }

    private static void fail(int ticket) {
        if (stopTicket(ticket)) changed("unavailable");
    }

    private static void watch(int ticket, MediaPlayer mp) {
        while (true) {
            try { Thread.sleep(150); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            synchronized (LOCK) {
                if (ticket != generation || player != mp) return;
                if (state == State.PLAYING) {
                    boolean done;
                    try { done = !mp.isPlaying(); } catch (Exception e) { done = true; }
                    if (done) { stopTicket(ticket); return; }
                }
            }
        }
    }

    private static String clean(String text) {
        String t = text.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1")
                .replaceAll("`+", " ").replaceAll("(?m)^\\s{0,3}#{1,6}\\s+", " ")
                .replaceAll("(?m)^\\s*[-*+]\\s+", " ").replaceAll("[*_|>#]+", " ")
                .replaceAll("\\s+", " ").trim();
        return t.length() <= 4000 ? t : t.substring(0, 4000).trim();
    }
}
