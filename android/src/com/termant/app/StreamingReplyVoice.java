package com.termant.app;

import android.content.Context;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Speaks stable reply pieces in order, preferring the installed offline Supertonic model. */
final class StreamingReplyVoice {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Session current;
    private StreamingReplyVoice() { }

    static boolean active() { Session s = current; return s != null && !s.failed; }
    static boolean owns(Chat.Message message) { Session s = current; return s != null && s.message == message; }

    // Session state and MediaPlayer/TTS ownership are serialized on the main looper.
    static void start(Context context, Chat.Message message, boolean spoken) {
        if (Looper.myLooper() != Looper.getMainLooper()) { MAIN.post(() -> start(context, message, spoken)); return; }
        stop(); // release the previous session before publishing a replacement
        Session session = new Session(context.getApplicationContext(), message, spoken);
        current = session;
        TermService service = TermService.get();
        if (service != null) service.setReplyVoiceActive(true);
        Speak.streamChanged();
        if (session.offlineMode) session.startOffline();
        else session.startPhone();
    }

    static void add(Chat.Message message, List<String> pieces) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            List<String> copy = new ArrayList<>(pieces);
            MAIN.post(() -> add(message, copy)); return;
        }
        Session s = current;
        if (s == null || s.message != message || s.failed) return;
        for (String p : pieces) {
            String cleaned = p.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1")
                    .replaceAll("[`*_#>|]+", " ").replaceAll("\\s+", " ").trim();
            if (!cleaned.isEmpty()) {
                if (s.offlineMode) s.offlinePending.offer(cleaned);
                else s.pending.add(cleaned);
            }
        }
        s.drain();
    }

    static void finish(Chat.Message message, String finalText) {
        if (Looper.myLooper() != Looper.getMainLooper()) { MAIN.post(() -> finish(message, finalText)); return; }
        Session s = current;
        if (s == null || s.message != message) return;
        s.finished = true; s.finalText = finalText;
        if (s.failed) s.fallback(); else s.drain();
    }

    /** A user stop, navigation away, a conflicting edit or a new player never restarts this reply. */
    static void stop() {
        if (Looper.myLooper() != Looper.getMainLooper()) { MAIN.post(StreamingReplyVoice::stop); return; }
        Session s = current;
        if (s == null) return;
        s.message.streamingVoiceCancelled = true;
        s.close();
    }

    private static final class Session {
        final Context context;
        final Chat.Message message;
        final boolean spoken;
        final List<String> pending = new ArrayList<>();
        TextToSpeech engine;
        boolean ready, submitted;
        volatile boolean failed;
        volatile boolean finished, offlineCancelled;
        final boolean offlineMode;
        final LinkedBlockingQueue<String> offlinePending = new LinkedBlockingQueue<>();
        final Semaphore offlineSlots = new Semaphore(2);
        final ArrayDeque<File> offlineReady = new ArrayDeque<>();
        Thread offlineWorker;
        MediaPlayer offlinePlayer;
        File offlinePlaying;
        boolean offlineDone;
        int offlinePlayed;
        final java.util.Set<String> waiting = new java.util.HashSet<>();
        int serial;
        String finalText = "";
        Session(Context context, Chat.Message message, boolean spoken) {
            this.context = context; this.message = message; this.spoken = spoken;
            this.offlineMode = OfflineReplyModel.present(context);
        }
        void startPhone() {
            try {
                engine = new TextToSpeech(context, status -> MAIN.post(() -> initialized(status)));
                MAIN.postDelayed(() -> { if (current == this && !ready && !failed) failed(); }, 15000);
            } catch (RuntimeException e) { failed(); }
        }

        /** Serialized cached engine; the next phrase can synthesize while the current one plays. */
        void startOffline() {
            offlineWorker = new Thread(() -> {
                OfflineReplyVoice.Guard guard = () -> current == this && !offlineCancelled;
                try (OfflineReplyVoice.Engine offline = OfflineReplyVoice.open(context, guard)) {
                    while (guard.current()) {
                        String words = offlinePending.poll(200, TimeUnit.MILLISECONDS);
                        if (words == null) {
                            if (finished && offlinePending.isEmpty()) break;
                            continue;
                        }
                        boolean acquired = false;
                        while (guard.current() && !(acquired = offlineSlots.tryAcquire(200, TimeUnit.MILLISECONDS))) { }
                        if (!acquired) break;
                        File wav = null;
                        boolean handedOff = false;
                        try {
                            wav = offline.synthesize(words, message.persona, guard);
                            if (!guard.current()) break;
                            final File delivered = wav;
                            if (!MAIN.post(() -> acceptOffline(delivered))) throw new IllegalStateException("main thread unavailable");
                            handedOff = true; // slot and file now belong to the main thread
                        } finally {
                            if (!handedOff) { if (wav != null) wav.delete(); offlineSlots.release(); }
                        }
                    }
                    if (guard.current()) MAIN.post(() -> {
                        if (current != this || failed) return;
                        offlineDone = true;
                        if (offlinePlayer == null && offlineReady.isEmpty()) close();
                    });
                } catch (Exception | LinkageError | OutOfMemoryError e) {
                    if (guard.current()) {
                        android.util.Log.w("Termant", "streaming offline voice unavailable: " + e.getClass().getSimpleName());
                        MAIN.post(() -> offlineFailure());
                    }
                }
            }, "termant-stream-supertonic");
            offlineWorker.start();
        }
        void acceptOffline(File wav) {
            if (current != this || failed || offlineCancelled) { wav.delete(); offlineSlots.release(); return; }
            offlineReady.add(wav);
            playOffline();
        }
        void playOffline() {
            if (current != this || failed || offlinePlayer != null) return;
            File wav = offlineReady.poll();
            if (wav == null) { if (offlineDone) close(); return; }
            offlinePlaying = wav;
            try {
                MediaPlayer player = new MediaPlayer();
                offlinePlayer = player;
                player.setDataSource(context, Uri.fromFile(wav));
                player.setOnPreparedListener(mp -> {
                    if (current != this || offlinePlayer != mp || failed) return;
                    try {
                        mp.start(); submitted = true; offlinePlayed++;
                        try { mp.setPlaybackParams(new PlaybackParams().setSpeed(Config.ttsRate(context))); }
                        catch (RuntimeException ignored) { }
                    } catch (RuntimeException e) { offlineFailure(); }
                });
                player.setOnCompletionListener(mp -> {
                    if (current != this || offlinePlayer != mp) return;
                    dropPlaying(); playOffline();
                });
                player.setOnErrorListener((mp, what, extra) -> {
                    if (current == this && offlinePlayer == mp) offlineFailure();
                    return true;
                });
                player.prepareAsync();
            } catch (Exception e) { offlineFailure(); }
        }
        void dropPlaying() {
            if (offlinePlayer != null) {
                try { offlinePlayer.release(); } catch (RuntimeException ignored) { }
                offlinePlayer = null;
            }
            if (offlinePlaying != null) { offlinePlaying.delete(); offlinePlaying = null; offlineSlots.release(); }
        }
        void releaseOffline() {
            offlineCancelled = true;
            if (offlineWorker != null) offlineWorker.interrupt();
            offlinePending.clear();
            dropPlaying();
            while (!offlineReady.isEmpty()) { offlineReady.remove().delete(); offlineSlots.release(); }
        }
        void offlineFailure() {
            if (current != this || failed) return;
            if (submitted) { message.streamingVoiceCancelled = true; close(); }
            else failed();
        }
        void initialized(int status) {
            if (current != this) { release(); return; }
            if (failed) return;
            if (status != TextToSpeech.SUCCESS || engine == null) { failed(); return; }
            try {
                Locale locale = "hi".equals(Lang.current(context)) ? new Locale("hi", "IN") : new Locale("en", "IN");
                int result = engine.setLanguage(locale);
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    if ("hi".equals(locale.getLanguage())) { failed(); return; }
                    locale = Locale.ENGLISH;
                    result = engine.setLanguage(locale);
                    if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) { failed(); return; }
                }
                android.speech.tts.Voice voice = PhoneReplyVoice.best(engine.getVoices(), locale, message.persona);
                if (voice != null) engine.setVoice(voice);
                engine.setPitch(PersonaVoice.pitch(message.persona));
                engine.setSpeechRate(Config.ttsRate(context));
                engine.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                    @Override public void onStart(String id) { }
                    @Override public void onDone(String id) { MAIN.post(() -> completed(id)); }
                    @Override public void onError(String id) { MAIN.post(() -> completed(id)); }
                    @Override public void onError(String id, int code) { MAIN.post(() -> completed(id)); }
                });
                ready = true;
                drain();
            } catch (RuntimeException e) { failed(); }
        }
        void drain() {
            if (current != this || offlineMode || !ready || failed) return;
            while (!pending.isEmpty()) {
                String chunk = pending.remove(0);
                int result;
                String id = "termant-stream-" + (++serial);
                try { result = engine.speak(chunk, TextToSpeech.QUEUE_ADD, null, id); }
                catch (RuntimeException e) { result = TextToSpeech.ERROR; }
                if (result != TextToSpeech.SUCCESS) {
                    if (!submitted) { failed(); return; }
                    // Some words may have played: do not replay a possibly duplicated reply.
                    message.streamingVoiceCancelled = true;
                    close(); return;
                }
                submitted = true; waiting.add(id);
            }
            if (finished && waiting.isEmpty()) close();
        }
        void completed(String id) {
            if (current != this) return;
            waiting.remove(id);
            if (finished && waiting.isEmpty() && pending.isEmpty()) close();
        }
        void failed() {
            if (current != this) return;
            failed = true; pending.clear(); release();
            if (offlineMode) releaseOffline();
            TermService service = TermService.get();
            if (service != null) service.setReplyVoiceActive(ReplySpeech.holding());
            Speak.streamChanged();
            if (finished) fallback();
        }
        void fallback() {
            if (current != this) return;
            TermService service = TermService.get();
            current = null; release();
            if (offlineMode) releaseOffline();
            if (service != null && !submitted && !message.streamingVoiceCancelled)
                service.streamingVoiceFallback(message, finalText, spoken);
        }
        void release() {
            if (engine != null) {
                try { engine.stop(); } catch (RuntimeException ignored) { }
                try { engine.shutdown(); } catch (RuntimeException ignored) { }
                engine = null;
            }
        }
        void close() {
            if (current != this) return;
            current = null; pending.clear(); release();
            if (offlineMode) releaseOffline();
            TermService service = TermService.get();
            if (service != null) service.setReplyVoiceActive(ReplySpeech.holding());
            Speak.streamChanged();
        }
    }
}
