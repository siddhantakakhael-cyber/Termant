package com.termant.app;

import java.util.ArrayList;
import java.util.List;

/** Bounded, lossless chunks for on-device inference (not a language detector). */
final class ReplyVoiceText {
    private ReplyVoiceText() { }
    static List<String> chunks(String text, int max) {
        if (max < 2) throw new IllegalArgumentException("chunk size");
        List<String> parts = new ArrayList<>();
        int pos = 0;
        while (pos < text.length()) {
            int end = Math.min(text.length(), pos + max);
            if (end < text.length()) {
                if (Character.isHighSurrogate(text.charAt(end - 1)) && Character.isLowSurrogate(text.charAt(end))) end--;
                int breakAt = -1;
                for (int i = end - 1; i > pos; i--) {
                    char c = text.charAt(i);
                    if (Character.isWhitespace(c) || c == '.' || c == '!' || c == '?' || c == '।') { breakAt = i + 1; break; }
                }
                if (breakAt > pos) end = breakAt;
            }
            parts.add(text.substring(pos, end));
            pos = end;
        }
        return parts;
    }
    static String language(String text) {
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) >= '\u0900' && text.charAt(i) <= '\u097f') return "hi";
        return "en";
    }
}
