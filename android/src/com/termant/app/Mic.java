package com.termant.app;

import android.content.Context;
import android.speech.RecognitionListener;
import android.util.Log;

/**
 * One microphone engine, whichever ear runs it: the phone's own speech
 * service, or Vosk on the phone itself. Both deliver results to the same
 * {@link RecognitionListener} the way the phone's service does — partial
 * words while they come, one result when the sentence ends — so the wake
 * word and the dictation do not know which engine heard them.
 */
interface Mic {

    /** Hears one utterance; the listener's callbacks arrive on the main thread. */
    void listen(RecognitionListener listener);

    /** The sentence ends now: whatever was heard is delivered as the result. */
    void finish();

    /** The utterance ends without a result. */
    void cancel();

    /** The ear is done for good; the microphone is released. */
    void destroy();

    /**
     * The engine to hear with: Vosk when it is switched on and its model is
     * here (falling back if its native side will not load), the phone's own
     * service otherwise. utteranceMs caps one Vosk utterance; the phone's
     * service has its own timeouts and ignores it.
     */
    static Mic create(Context c, int utteranceMs) {
        if (Config.nemotronVoice(c)) return new NemotronMic(c, false);
        if (VoskVoice.usable(c)) {
            try {
                return new VoskMic(c, utteranceMs);
            } catch (Throwable t) {
                // no native library, or the model will not open: the phone's ear still works
                Log.i("Termant", "vosk: falling back to the speech service: " + t);
            }
        }
        return new PhoneMic(c);
    }
}
