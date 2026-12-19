package com.termant.app;

import java.util.Locale;

/** Small fail-closed checks shared by screen inspection and automation. */
final class ScreenSafety {
    private ScreenSafety() { }

    static boolean secretHint(String hint) {
        if (hint == null) return false;
        String s = hint.toLowerCase(Locale.ROOT);
        if (s.contains("password") || s.contains("passcode") || s.contains("पासवर्ड") || s.contains("ओटीपी")) return true;
        for (String word : s.split("[^a-z]+"))
            if (word.equals("pin") || word.equals("otp")) return true;
        return false;
    }

    static boolean sameSnapshot(int described, int current) {
        return described != 0 && described == current;
    }
}
