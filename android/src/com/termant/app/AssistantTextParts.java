package com.termant.app;

/** Accumulates distinct assistant text parts without mixing in tool output. */
final class AssistantTextParts {
    private final StringBuilder completed = new StringBuilder();
    private final StringBuilder current = new StringBuilder();
    private String part = "";

    void append(String id, String delta) {
        if (!id.equals(part)) {
            String previous = current.toString().replaceFirst("^\\s+", "");
            if (!previous.trim().isEmpty()) {
                if (completed.length() > 0) completed.append("\n\n");
                completed.append(previous);
            }
            current.setLength(0);
            part = id;
        }
        if (delta != null) current.append(delta);
    }

    String prefix() { return completed.toString(); }

    String snapshot() {
        String tail = current.toString().replaceFirst("^\\s+", "");
        return combine(prefix(), tail);
    }

    static String combine(String prefix, String last) {
        String a = prefix == null ? "" : prefix;
        String b = last == null ? "" : last;
        if (a.trim().isEmpty()) return b;
        if (b.trim().isEmpty()) return a;
        return a + "\n\n" + b;
    }
}
