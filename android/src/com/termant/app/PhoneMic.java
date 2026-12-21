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
    private final boolean googleOnly;
    static android.content.ComponentName googleService(Context c) {
        android.content.Intent intent = new android.content.Intent(android.speech.RecognitionService.SERVICE_INTERFACE)
                .setPackage("com.google.android.googlequicksearchbox");
        java.util.List<android.content.pm.ResolveInfo> services = c.getPackageManager().queryIntentServices(intent, 0);
        for (android.content.pm.ResolveInfo info : services) if (info.serviceInfo != null && info.serviceInfo.exported)
            return new android.content.ComponentName(info.serviceInfo.packageName, info.serviceInfo.name);
        return null;
    }

    PhoneMic(Context context) {
        this(context, false);
    }

    PhoneMic(Context context, boolean googleOnly) {
        this.context = context;
        this.googleOnly = googleOnly;
    }

    @Override
    public void listen(RecognitionListener listener) {
        if (recognizer == null) {
            if (googleOnly) {
                android.content.ComponentName service = googleService(context);
                if (service == null) throw new IllegalStateException("Google speech service unavailable");
                recognizer = SpeechRecognizer.createSpeechRecognizer(context, service);
            } else recognizer = SpeechRecognizer.createSpeechRecognizer(context);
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
