package com.termant.app;

import java.util.ArrayDeque;

/** In-memory FIFO for explicit hands-free mode. Never consumes while busy or awaiting approval. */
final class HandsFreeQueue {
    private static final int MAX = 32;
    private final ArrayDeque<String> entries = new ArrayDeque<>();

    boolean offer(String text) {
        String value = text == null ? "" : text.trim();
        if (value.isEmpty() || entries.size() >= MAX) return false;
        entries.addLast(value);
        return true;
    }

    String take(boolean busy, boolean waitingForUser, boolean targetStillValid) {
        if (busy || waitingForUser || !targetStillValid) return null;
        return entries.pollFirst();
    }

    int size() { return entries.size(); }
    void clear() { entries.clear(); }
}
