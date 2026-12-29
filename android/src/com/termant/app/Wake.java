package com.termant.app;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.SpeechRecognizer;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Waits for the words "hey Termant" so the user can give the agent a task by
 * voice without touching the phone. It runs as long as the service does: when
 * the wake word is heard it waits for the task, sends it to the chat, and goes
 * back to listening. The phone's speech service hears the words; whether it
 * keeps working with the screen locked is up to the phone.
 */
final class Wake implements RecognitionListener {

    /** What the service wants of the listener; all callbacks are on the main thread. */
    interface Sink {
        /** The task heard after the wake word. */
        void onCommand(String text, String persona);

        /** Consume a wake for the settings test without starting a command. */
        boolean onWakeDetected(String persona);

        /** The wake word was just heard: the next words are the task. */
        void onArmed(boolean armed);

        /** Listening cannot go on: "detail" says why, and the setting is turned off. */
        void onProblem(String detail);
    }

    /**
     * "termant" and the words a microphone writes for it — in Latin letters,
     * and in Devanagari too, for when the offline Hindi model writes it that
     * way ("टर्मेंट").
     */
    private static final Pattern WAKE = Pattern.compile(
            "t[ea]a?r?m[ae]?nt|टर्मे?न्ट|टर्में?ट|टरमं?ट",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final int ARMED_FOR_MS = 15 * 1000;
    private static final int MOST_ERRORS = 5;
    /** The phone speech service applies its own timeout. */
    private static final int HEAR_MS = 15_000;

    private final Context context;
    private final Sink sink;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Mic mic;
    private OfflineWake offline;
    private boolean offlineCommand;
    private String detectedPersona = "";
    private long lastOfflineTrigger = -1000;
    private boolean wanted;
    private boolean suspended;
    private boolean armed;
    private boolean ignoring;
    private int errors;

    Wake(Context context, Sink sink) {
        this.context = context;
        this.sink = sink;
    }

    boolean isOn() {
        return wanted;
    }

    void start() { start(false); }

    void start(boolean hold) {
        if (wanted) return;
        wanted = true;
        suspended = hold;
        errors = 0;
        if (!suspended) listening();
    }

    void stop() {
        wanted = false;
        main.removeCallbacks(disarm);
        main.removeCallbacks(listeningNow);
        armed = false;
        cancelRec();
        stopOffline();
        sink.onArmed(false);
    }

    /** While the app's own microphone button listens, this one must be quiet. */
    void suspend(boolean on) {
        if (suspended == on) return;
        suspended = on;
        if (on) {
            armed = false;
            main.removeCallbacks(disarm);
            main.removeCallbacks(listeningNow);
            sink.onArmed(false);
            cancelRec();
            stopOffline();
        } else if (wanted) {
            errors = 0;
            listening();
        }
    }

    void destroy() {
        stop();
        if (mic != null) {
            try {
                mic.destroy();
            } catch (Exception e) {
                // already gone
            }
            mic = null;
        }
    }

    private final Runnable listeningNow = new Runnable() {
        @Override
        public void run() {
            listening();
        }
    };

    /** Asks the engine to listen once more; it ends after every answer. */
    private void listening() {
        if (!wanted || suspended) return;
        if (Config.offlineWake(context) && !offlineCommand) {
            listenOffline();
            return;
        }
        if (!Voice.available(context)) {
            giveUp("no speech service");
            return;
        }
        if (mic == null) {
            try {
                mic = Mic.create(context, HEAR_MS);
            } catch (Exception e) {
                giveUp(String.valueOf(e.getMessage()));
                return;
            }
        }
        errors = 0;
        ignoring = false;
        try {
            mic.listen(this);
        } catch (Exception e) {
            fail(e);
        }
    }

    private void listenOffline() {
        if (offline != null) return;
        final OfflineWake[] owner = new OfflineWake[1];
        owner[0] = new OfflineWake(context, new OfflineWake.Listener() {
            @Override public void detected(String persona) {
                if (offline != owner[0] || !wanted || suspended) return;
                long now = android.os.SystemClock.elapsedRealtime();
                if (now - lastOfflineTrigger < HotwordGate.COOLDOWN_MS) return;
                lastOfflineTrigger = now;
                offline = null; // worker has released the only AudioRecord
                if (sink.onWakeDetected(persona)) {
                    main.postDelayed(listeningNow, HotwordGate.COOLDOWN_MS);
                    return;
                }
                detectedPersona = persona;
                offlineCommand = true;
                arm();
                // SpeechRecognizer owns the mic after KWS releases it. This is
                // deliberately a pause-and-speak handoff; pre-roll cannot be
                // injected into the platform recognizer.
                listening();
            }
            @Override public void problem(String message) {
                if (offline == owner[0] && wanted && !suspended) { offline = null; giveUp(message); }
            }
            @Override public void stopped() {
                if (offline != owner[0]) return;
                offline = null;
                if (wanted && !suspended && !offlineCommand) main.postDelayed(listeningNow, 300);
            }
        });
        offline = owner[0];
        offline.start();
    }

    private void stopOffline() {
        if (offline != null) offline.cancel();
        offlineCommand = false;
        detectedPersona = "";
    }

    private void fail(Exception e) {
        android.util.Log.i("Termant", "wake: " + e);
        errors++;
        if (errors >= MOST_ERRORS) giveUp(String.valueOf(e.getMessage()));
        else if (wanted && !suspended) main.postDelayed(listeningNow, 2000);
    }

    private void giveUp(String detail) {
        wanted = false;
        armed = false;
        main.removeCallbacks(disarm);
        main.removeCallbacks(listeningNow);
        cancelRec();
        stopOffline();
        sink.onArmed(false);
        sink.onProblem(detail);
    }

    private void cancelRec() {
        if (mic == null) return;
        ignoring = true;
        try {
            mic.cancel();
        } catch (Exception e) {
            // already gone
        }
    }

    private void arm() {
        if (armed) return;
        armed = true;
        main.removeCallbacks(disarm);
        main.postDelayed(disarm, ARMED_FOR_MS);
        sink.onArmed(true);
    }

    private final Runnable disarm = new Runnable() {
        @Override
        public void run() {
            if (armed) {
                armed = false;
                sink.onArmed(false);
                if (offlineCommand) {
                    offlineCommand = false; detectedPersona = ""; cancelRec();
                    if (wanted && !suspended) main.postDelayed(listeningNow, 800);
                }
            }
        }
    };

    /**
     * One result of the speech service: while it waits for the wake word, the
     * words after it (if any) are the task; after the wake word, the next
     * words are the task.
     */
    private void heard(String text, boolean last) {
        if (!wanted || suspended) return;
        String n = norm(text);
        if (!last) {
            if (!armed && WAKE.matcher(n).find()) arm();
            return;
        }
        Matcher m = WAKE.matcher(n);
        boolean found = m.find();
        if (found && armed) {
            if (norm(tailAfter(text, m.end())).length() < 3) return; // the wake word again
            command(tailAfter(text, m.end()));
        } else if (armed) {
            command(text);
        } else if (found) {
            String tail = tailAfter(text, m.end());
            if (norm(tail).length() >= 3) command(tail);
            else arm();
        }
    }

    private void command(String raw) {
        String text = raw.replaceFirst("^[^\\p{L}\\p{N}]+", "").trim();
        if (norm(text).length() < 2) return;
        armed = false;
        main.removeCallbacks(disarm);
        sink.onArmed(false);
        String persona = offlineCommand ? detectedPersona : "";
        offlineCommand = false;
        detectedPersona = "";
        if (Config.offlineWake(context)) cancelRec();
        sink.onCommand(text, persona);
        if (wanted && !suspended && Config.offlineWake(context)) main.postDelayed(listeningNow, HotwordGate.COOLDOWN_MS);
    }

    /** Combining vowel signs and virama are essential parts of Devanagari words. */
    private static boolean isWordChar(char c) {
        int type = Character.getType(c);
        return Character.isLetterOrDigit(c) || type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK || type == Character.ENCLOSING_MARK;
    }

    private static String norm(String s) {
        // Any script's letters and digits count: the offline Hindi model
        // writes what it hears in Devanagari, and that is words too.
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = Character.toLowerCase(s.charAt(i));
            if (isWordChar(c)) out.append(c);
        }
        return out.toString();
    }

    /** What the raw words say from the given place in the counted letters on. */
    private static String tailAfter(String raw, int counted) {
        int seen = 0;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (isWordChar(c)) {
                if (seen == counted) return raw.substring(i);
                seen++;
            }
        }
        return "";
    }

    // ------------------------------------------------------------ RecognitionListener

    @Override
    public void onPartialResults(Bundle partial) {
        if (ignoring) return;
        String text = Voice.words(partial);
        if (!text.isEmpty() && !offlineCommand) heard(text, false);
    }

    @Override
    public void onResults(Bundle results) {
        if (ignoring) return;
        String text = Voice.words(results);
        if (offlineCommand) {
            if (!text.isEmpty()) command(text);
            else { offlineCommand = false; detectedPersona = ""; cancelRec(); disarm.run(); main.postDelayed(listeningNow, 800); }
        } else if (!text.isEmpty()) heard(text, true);
    }

    @Override
    public void onError(int error) {
        android.util.Log.i("Termant", "wake: error " + error);
        if (ignoring || !wanted || suspended) return;
        if (offlineCommand && error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
            offlineCommand = false; detectedPersona = ""; cancelRec(); disarm.run();
            main.postDelayed(listeningNow, 800); return;
        }
        if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
            giveUp("microphone not allowed");
            return;
        }
        errors++;
        if (errors >= MOST_ERRORS) giveUp("the speech service stopped (error " + error + ")");
        else main.postDelayed(listeningNow, 2000);
    }

    @Override
    public void onEndOfSpeech() {
        if (ignoring) return;
        if (wanted && !suspended && !offlineCommand) main.postDelayed(listeningNow, 300);
    }

    @Override
    public void onReadyForSpeech(Bundle params) {
    }

    @Override
    public void onBeginningOfSpeech() {
    }

    @Override
    public void onRmsChanged(float rmsdB) {
    }

    @Override
    public void onBufferReceived(byte[] buffer) {
    }

    @Override
    public void onEvent(int eventType, Bundle params) {
    }
}
