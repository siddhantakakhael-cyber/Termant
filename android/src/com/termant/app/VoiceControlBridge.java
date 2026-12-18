package com.termant.app;

import android.content.Context;
import android.util.Log;

/** Java/Kotlin build-order bridge: plain javac runs before Gradle compiles Kotlin. */
final class VoiceControlBridge {
    private static final String TAG = "TermantVoice";
    private VoiceControlBridge() { }

    static boolean screenReaderEnabled(Context context) {
        Object value = invoke("com.termant.app.ScreenReader", "isEnabled",
                new Class<?>[]{Context.class}, context);
        return Boolean.TRUE.equals(value);
    }

    static Context screenReaderContext() {
        Object value = invoke("com.termant.app.ScreenReader", "current", new Class<?>[0]);
        return value instanceof Context ? (Context) value : null;
    }

    static Context voiceServiceContext() {
        Object value = invoke("com.termant.app.VoiceService", "overlayContext", new Class<?>[0]);
        return value instanceof Context ? (Context) value : null;
    }

    static void toggleVoice(Context context) {
        invoke("com.termant.app.VoiceService", "toggleFromCapsule",
                new Class<?>[]{Context.class}, context);
    }

    private static Object invoke(String className, String methodName, Class<?>[] types, Object... args) {
        try {
            Class<?> type = Class.forName(className);
            return type.getMethod(methodName, types).invoke(null, args);
        } catch (Exception e) {
            Log.w(TAG, "Voice control bridge could not call " + className + "." + methodName, e);
            return null;
        }
    }
}
