package com.termant.app;

import android.content.Context;
import android.speech.RecognitionListener;

/** Shared interface for the phone speech recognizer. */
interface Mic {

    /** Hears one utterance; the listener's callbacks arrive on the main thread. */
    void listen(RecognitionListener listener);

    /** The sentence ends now: whatever was heard is delivered as the result. */
    void finish();

    /** The utterance ends without a result. */
    void cancel();

    /** The ear is done for good; the microphone is released. */
    void destroy();

    /** Uses the phone speech service; its own timeouts apply. */
    static Mic create(Context c, int utteranceMs) {
        return new PhoneMic(c);
    }
}
