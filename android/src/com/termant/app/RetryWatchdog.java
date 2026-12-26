package com.termant.app;

import java.util.HashSet;
import java.util.Set;

/** Bounds provider retries even when stdout is silent. One instance per attempt. */
final class RetryWatchdog implements AutoCloseable {
    interface Clock { long now(); }
    private final long timeout;
    private final Clock clock;
    private final Runnable expired;
    private final Thread thread;
    private final Set<String> activeTools = new HashSet<>();
    private long firstRetry = -1;
    private boolean pending, work, untrackedWork, closed, fired;

    RetryWatchdog(long timeout, Clock clock, Runnable expired) {
        this.timeout = timeout;
        this.clock = clock;
        this.expired = expired;
        thread = new Thread(this::watch, "termant-retry-watchdog");
        thread.setDaemon(true);
        thread.start();
    }

    /** Retries share one budget. Never interrupt an active or untracked tool. */
    synchronized long retry() {
        if (closed || untrackedWork || !activeTools.isEmpty()) return 0;
        if (firstRetry < 0) firstRetry = clock.now();
        pending = true;
        return firstRetry + timeout;
    }
    /** A new try does not reset the budget without actual progress. */
    synchronized void attempting() { }
    /** Fresh reasoning earns a new budget if it later reports another retry. */
    synchronized void reasoning() { if (!closed) { pending = false; firstRetry = -1; } }
    /** A displayed answer or completed stdout step rules out automatic replay. */
    synchronized void progress() { work = true; pending = false; firstRetry = -1; }
    synchronized void toolStarted(String id) {
        progress();
        if (id == null || id.isEmpty()) untrackedWork = true;
        else activeTools.add(id);
    }
    synchronized void toolFinished(String id) {
        // Missing IDs cannot prove which concurrent tool ended: fail closed.
        if (id != null && !id.isEmpty()) activeTools.remove(id);
    }
    synchronized boolean hasProgress() { return work || untrackedWork || !activeTools.isEmpty(); }
    synchronized boolean fired() { return fired; }

    private void watch() {
        try {
            while (true) {
                Thread.sleep(100);
                synchronized (this) {
                    if (closed) return;
                    if (!pending || untrackedWork || !activeTools.isEmpty() || firstRetry < 0
                            || clock.now() - firstRetry < timeout) continue;
                    fired = true;
                    closed = true;
                }
                expired.run();
                return;
            }
        } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }

    /** Wait for a firing callback so it cannot kill the next attempt's server. */
    @Override public void close() {
        synchronized (this) { closed = true; }
        thread.interrupt();
        try { thread.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
