package com.termant.app;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.SpeechRecognizer;
import android.util.Log;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.SpeechService;

import java.io.IOException;
import java.util.ArrayList;

/**
 * Hears through Vosk on the phone itself and delivers what it hears the way
 * the phone's own service does: partial words while they come, one result
 * when the sentence ends, the same errors the wake word and the dictation
 * already understand. One utterance at a time — each gets a fresh
 * recognizer and a fresh microphone, and every path ends by letting the
 * microphone go, so a call or the wake word can have it back.
 *
 * <p>All of its methods and all of Vosk's callbacks run on the main thread
 * (Vosk's service posts them there), so the fields need no locking.
 */
final class VoskMic implements Mic {

    /** Vosk hears PCM at this rate; its small English model is trained for it. */
    private static final float RATE = 16000f;

    private final Context context;
    /** One utterance's outer limit in milliseconds; the phone's service has its own. */
    private final int utteranceMs;
    /** The phone's service never calls back inside startListening; neither does this. */
    private final Handler main = new Handler(Looper.getMainLooper());

    private RecognitionListener listener;
    private Recognizer recognizer;
    private SpeechService service;
    /** The utterance is over: anything still queued behind it is stale. */
    private boolean done;
    /** finish() was asked: the next final result is the answer to deliver. */
    private boolean finishing;

    VoskMic(Context context, int utteranceMs) {
        this.context = context;
        this.utteranceMs = utteranceMs;
    }

    @Override
    public void listen(RecognitionListener l) {
        cancel();
        listener = l;
        done = false;
        finishing = false;
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            fail(l, SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS);
            return;
        }
        try {
            // The first load reads the model from disk (the service warms it in
            // the background); after that this is just a recognizer to feed.
            Model model = VoskVoice.model(context);
            recognizer = new Recognizer(model, RATE);
            // A pause of two seconds ends the sentence — as patient as the
            // phone's service, so mid-sentence pauses are not cut in half.
            recognizer.setEndpointerDelays(5.0f, 2.0f, 25.0f);
            service = new SpeechService(recognizer, RATE);
            if (!service.startListening(vosk, utteranceMs)) {
                throw new IOException("the microphone is busy");
            }
        } catch (Throwable t) {
            Log.i("Termant", "vosk: cannot start: " + t);
            release();
            fail(l, SpeechRecognizer.ERROR_RECOGNIZER_BUSY);
        }
    }

    /** An error that found the engine dead on arrival, delivered the way the phone does. */
    private void fail(final RecognitionListener l, final int code) {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (listener == l && !done) l.onError(code);
            }
        });
    }

    @Override
    public void finish() {
        SpeechService s = service;
        if (s == null || done) return;
        finishing = true;
        try {
            // the thread ends with the words it has, and they come as the result
            if (!s.stop()) finishing = false;
        } catch (Exception e) {
            finishing = false;
        }
    }

    @Override
    public void cancel() {
        done = true;
        finishing = false;
        listener = null;
        release();
    }

    @Override
    public void destroy() {
        cancel();
    }

    /** Stops the thread, releases the microphone, closes the recognizer. */
    private void release() {
        SpeechService s = service;
        service = null;
        Recognizer r = recognizer;
        recognizer = null;
        if (s != null) {
            try {
                s.cancel(); // pause, stop, join: no callback comes after this
            } catch (Exception ignored) {
                // already stopped
            }
            try {
                s.shutdown(); // the AudioRecord goes back to the phone
            } catch (Exception ignored) {
                // already released
            }
        }
        if (r != null) {
            try {
                r.close();
            } catch (Exception ignored) {
                // already closed
            }
        }
    }

    // ------------------------------------------------------------ Vosk's callbacks

    private final org.vosk.android.RecognitionListener vosk = new org.vosk.android.RecognitionListener() {
        @Override
        public void onPartialResult(String hypothesis) {
            if (done || listener == null) return;
            String words = text(hypothesis, "partial");
            if (!words.isEmpty()) listener.onPartialResults(bundle(words));
        }

        @Override
        public void onResult(String hypothesis) {
            // silence ended the sentence: one utterance, then the ear is free
            if (done || listener == null) return;
            done = true;
            String words = text(hypothesis, "text");
            release();
            RecognitionListener l = listener;
            l.onEndOfSpeech();
            l.onResults(bundle(words));
        }

        @Override
        public void onFinalResult(String hypothesis) {
            if (finishing && !done && listener != null) {
                // the dictation's "done": whatever was heard is the answer
                done = true;
                String words = text(hypothesis, "text");
                release();
                listener.onResults(bundle(words));
                return;
            }
            release(); // a cancel's tail, or a thread that ended on its own
        }

        @Override
        public void onError(Exception e) {
            if (done) return;
            done = true;
            release();
            if (listener == null) return;
            boolean permission = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED;
            listener.onError(permission
                    ? SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                    : SpeechRecognizer.ERROR_RECOGNIZER_BUSY);
        }

        @Override
        public void onTimeout() {
            if (done) return;
            done = true;
            release();
            if (listener != null) listener.onError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT);
        }
    };

    /** Vosk speaks JSON: {"partial": "..."} while it is unsure, {"text": "..."} when done. */
    private static String text(String json, String key) {
        try {
            return new JSONObject(json).optString(key, "").trim();
        } catch (Exception e) {
            return "";
        }
    }

    /** The one shape Voice.words and Wake read: the phone's results bundle. */
    private static Bundle bundle(String words) {
        Bundle b = new Bundle();
        ArrayList<String> heard = new ArrayList<>(1);
        heard.add(words);
        b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, heard);
        return b;
    }
}
