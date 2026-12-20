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

    /** Prefer one exact label, then one substring; never guess between duplicates. */
    static int uniqueLabel(java.util.List<String> labels, String text) {
        if (text == null || text.trim().isEmpty()) return -1;
        String want = text.trim().toLowerCase(Locale.ROOT);
        int match = -1;
        for (int pass = 0; pass < 2; pass++) {
            match = -1;
            for (int i = 0; i < labels.size(); i++) {
                String label = labels.get(i) == null ? "" : labels.get(i).toLowerCase(Locale.ROOT);
                if (pass == 0 ? label.equals(want) : label.contains(want)) {
                    if (match >= 0) return -2;
                    match = i;
                }
            }
            if (match >= 0) return match;
        }
        return -1;
    }

    static boolean sameSnapshot(int described, int current) {
        return described != 0 && described == current;
    }
}
