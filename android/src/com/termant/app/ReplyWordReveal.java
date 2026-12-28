package com.termant.app;

/** View-only word reveal; never changes the stored or spoken reply. */
final class ReplyWordReveal {
    private String text = "";
    private int shown;
    private boolean finished;

    void update(String value, boolean complete) {
        String next = value == null ? "" : value;
        if (shown > next.length() || !next.regionMatches(0, text, 0, shown)) shown = 0;
        text = next;
        finished = complete;
    }

    boolean hasNext() { return nextEnd() > shown; }
    String visible() { return text.substring(0, shown); }

    void advance() { shown = nextEnd(); }

    private int nextEnd() {
        int length = text.length(), end = shown;
        while (end < length && Character.isWhitespace(text.codePointAt(end)))
            end += Character.charCount(text.codePointAt(end));
        while (end < length && !Character.isWhitespace(text.codePointAt(end)))
            end += Character.charCount(text.codePointAt(end));
        // Do not expose half of a word that is still arriving.
        if (end == length && !finished && end > shown
                && !Character.isWhitespace(text.codePointBefore(end))) return shown;
        return end;
    }
}
