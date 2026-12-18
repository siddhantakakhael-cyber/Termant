package com.termant.app;

import android.content.Context;
import android.speech.RecognitionListener;
import android.speech.SpeechRecognizer;

/**
 * The phone's own speech service as an engine: what every dictation and
 * every wake word used before Vosk came. It hears through whatever service
 * the phone ships (usually Google's) and needs the network the phone's
 * service needs.
 */
final class PhoneMic implements Mic {

    private final Context context;
    private SpeechRecognizer recognizer;

    PhoneMic(Context context) {
        this.context = context;
    }

    @Override
    public void listen(RecognitionListener listener) {
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context);
        }
        recognizer.setRecognitionListener(listener);
        recognizer.startListening(Voice.request(context));
    }

    @Override
    public void finish() {
        if (recognizer == null) return;
        try {
            recognizer.stopListening();
        } catch (Exception e) {
            // the service went away between the tap and the call
        }
    }

    @Override
    public void cancel() {
        if (recognizer == null) return;
        try {
            recognizer.cancel();
        } catch (Exception e) {
            // the service is already gone
        }
    }

    @Override
    public void destroy() {
        cancel();
        if (recognizer != null) {
            try {
                recognizer.destroy();
            } catch (Exception e) {
                // the service is already gone
            }
            recognizer = null;
        }
    }
}
