package com.termant.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Short stable pieces of the visible reply, spoken in order with the phone TTS engine. */
final class StreamingReplyVoice {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Session current;
    private StreamingReplyVoice() { }

    static boolean active() { return current != null && !current.failed; }
    static boolean owns(Chat.Message message) { return current != null && current.message == message; }

    static void start(Context context, Chat.Message message, boolean spoken) {
        Session session = new Session(context.getApplicationContext(), message, spoken);
        current = session;
        TermService service = TermService.get();
        if (service != null) service.setReplyVoiceActive(true);
        Speak.streamChanged();
        try {
            session.engine = new TextToSpeech(session.context, status -> MAIN.post(() -> session.initialized(status)));
            MAIN.postDelayed(() -> { if (current == session && !session.ready && !session.failed) session.failed(); }, 15000);
        } catch (RuntimeException e) { session.failed(); }
    }

    static void add(Chat.Message message, List<String> pieces) {
        if (!owns(message)) return;
        Session s = current;
        for (String p : pieces) {
            String cleaned = p.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1")
                    .replaceAll("[`*_#>|]+", " ").replaceAll("\\s+", " ").trim();
            if (!cleaned.isEmpty()) s.pending.add(cleaned);
        }
        s.drain();
    }

    static void finish(Chat.Message message, String finalText) {
        if (!owns(message)) return;
        Session s = current;
        s.finished = true; s.finalText = finalText;
        if (s.failed) s.fallback(); else s.drain();
    }

    /** A user stop, navigation away, a conflicting edit or a new player never restarts this reply. */
    static void stop() {
        if (current == null) return;
        Session s = current;
        s.message.streamingVoiceCancelled = true;
        s.close();
    }

    private static final class Session {
        final Context context;
        final Chat.Message message;
        final boolean spoken;
        final List<String> pending = new ArrayList<>();
        TextToSpeech engine;
        boolean ready, failed, finished, submitted;
        final java.util.Set<String> waiting = new java.util.HashSet<>();
        int serial;
        String finalText = "";
        Session(Context context, Chat.Message message, boolean spoken) {
            this.context = context; this.message = message; this.spoken = spoken;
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
            if (current != this || !ready || failed) return;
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
            TermService service = TermService.get();
            if (service != null) service.setReplyVoiceActive(ReplySpeech.holding());
            Speak.streamChanged();
            if (finished) fallback();
        }
        void fallback() {
            if (current != this) return;
            TermService service = TermService.get();
            current = null; release();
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
            TermService service = TermService.get();
            if (service != null) service.setReplyVoiceActive(ReplySpeech.holding());
            Speak.streamChanged();
        }
    }
}
