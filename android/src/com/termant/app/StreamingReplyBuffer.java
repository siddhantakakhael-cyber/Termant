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
        // Exception for very long unbroken URLs/identifiers: after 120 unchanged
        // characters across snapshots, make bounded progress without cutting a surrogate.
        if (!finished) {
            int shared = common(previous, text);
            if (shared - Math.max(stable, emitted) >= 120) stable = shared;
        }
        previous = text;
        while (stable > emitted) {
            int max = Math.min(stable, emitted + 120);
            int end = -1;
            for (int i = emitted; i < max; i++) {
                char c = text.charAt(i);
                if ((c == '.' || c == '!' || c == '?' || c == '।' || c == '\n' || c == ',')
                        && i + 1 - emitted >= (c == ',' ? 18 : 12) && (i + 1 == text.length() || Character.isWhitespace(text.charAt(i + 1)))) {
                    end = i + 1; break;
                }
            }
            if (end < 0 && (max - emitted >= (emitted == 0 ? 14 : 36) || finished)) {
                if (finished && max == stable) end = max;
                else for (int i = max - 1; i > emitted; i--) if (Character.isWhitespace(text.charAt(i))) { end = i + 1; break; }
            }
            // A long uninterrupted URL, identifier or code token must not stall
            // all later speech until the entire model response finishes.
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

    private static int completeWords(String text) {
        for (int i = text.length() - 1; i >= 0; i--)
            if (Character.isWhitespace(text.charAt(i))) return i + 1;
        return 0;
    }

    private static int common(String a, String b) {
        int n = Math.min(a.length(), b.length()), i = 0;
        while (i < n && a.charAt(i) == b.charAt(i)) i++;
        if (i > 0 && i < b.length() && Character.isHighSurrogate(b.charAt(i - 1)) && Character.isLowSurrogate(b.charAt(i))) i--;
        return i;
    }
}
