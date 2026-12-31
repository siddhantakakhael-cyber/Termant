package com.termant.app;

import java.util.ArrayList;
import java.util.List;

/** Stable, bounded text from successive displayed reply snapshots. No Android dependency. */
final class StreamingReplyBuffer {
    private String previous = "";
    private int emitted;
    private boolean changed;

    boolean changed() { return changed; }

    List<String> update(String value, boolean finished) {
        List<String> result = new ArrayList<>();
        if (changed) return result;
        String text = value == null ? "" : value;
        // Each queued phrase stays bounded; do not silently drop later reply text.
        if (emitted > text.length() || !text.regionMatches(0, previous, 0, emitted)) {
            changed = true; return result; // already spoken text was revised: do not guess
        }
        // A trailing whitespace commits the preceding word immediately. Only
        // the last unfinished word remains speculative on the first snapshot.
        int stable = finished ? text.length() : completeWords(text);
        previous = text;
        while (stable > emitted) {
            int max = Math.min(stable, emitted + 120);
            int end = -1;
            for (int i = emitted; i < max; i++) {
                char c = text.charAt(i);
                if ((c == '.' || c == '!' || c == '?' || c == '।' || c == '\n'
                        || (c == ',' && i + 1 - emitted >= 18))
                        && (i + 1 == text.length() || Character.isWhitespace(text.charAt(i + 1)))) {
                    end = i + 1; break;
                }
            }
            // Start the first utterance immediately once enough complete words exist.
            // The unbounded trailing word stays speculative until its delimiter.
            if (end < 0 && emitted == 0 && max == stable) {
                String ready = text.substring(0, stable).trim();
                if (ready.length() >= 12 || wordCount(ready) >= 2) end = stable;
            }
            // Later phrases prefer a sentence; exceptionally long ones remain bounded.
            if (end < 0 && (max - emitted >= 120 || finished)) {
                if (finished && max == stable) end = max;
                else for (int i = max - 1; i > emitted; i--) if (Character.isWhitespace(text.charAt(i))) { end = i + 1; break; }
            }
            // Once a long token is complete, keep each utterance bounded.
            if (end < 0 && max - emitted >= 120) {
                end = max;
                if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))
                        && Character.isLowSurrogate(text.charAt(end))) end--;
            }
            if (end < 0 && finished && max > emitted) {
                end = max;
                if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))
                        && Character.isLowSurrogate(text.charAt(end))) end--;
            }
            if (end <= emitted) break; // wait for a complete word/sentence
            String chunk = text.substring(emitted, end).trim();
            emitted = end;
            if (!chunk.isEmpty()) result.add(chunk);
        }
        return result;
    }

    private static int wordCount(String text) {
        int words = 0; boolean inWord = false;
        for (int i = 0; i < text.length(); i++) {
            boolean whitespace = Character.isWhitespace(text.charAt(i));
            if (!whitespace && !inWord) words++;
            inWord = !whitespace;
        }
        return words;
    }

    private static int completeWords(String text) {
        if (!text.isEmpty()) {
            char last = text.charAt(text.length() - 1);
            if (last == '.' || last == '?' || last == '!' || last == '।' || last == ',' || last == '\n') return text.length();
        }
        for (int i = text.length() - 1; i >= 0; i--)
            if (Character.isWhitespace(text.charAt(i))) return i + 1;
        return 0;
    }

}
