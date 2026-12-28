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
    private final Set<String> preparingTools = new HashSet<>();
    private long firstRetry = -1;
    private long providerDeadline = -1;
    private static final long PROVIDER_GRACE_MS = 800;
    private boolean pending, work, toolWork, untrackedWork, closed, fired;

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
        if (closed || untrackedWork || !activeTools.isEmpty() || !preparingTools.isEmpty()) return 0;
        if (firstRetry < 0) firstRetry = clock.now();
        pending = true;
        return firstRetry + timeout;
    }
    /** A new try does not reset the budget without actual progress. */
    synchronized void attempting() { }
    /** Fresh reasoning earns a new budget if it later reports another retry. */
    synchronized void reasoning() { if (!closed) { pending = false; firstRetry = -1; providerDeadline = -1; } }
    /** Allow a short interval for a multiline provider error to finish printing. */
    synchronized void providerRejected() {
        if (closed || work || untrackedWork || !activeTools.isEmpty() || !preparingTools.isEmpty() || providerDeadline >= 0) return;
        providerDeadline = clock.now() + PROVIDER_GRACE_MS;
    }
    /** A displayed answer or completed stdout step rules out automatic replay. */
    synchronized void progress() { work = true; pending = false; firstRetry = -1; providerDeadline = -1; }
    /** Input generation alone is not execution. Do not interrupt it while live. */
    synchronized void toolInputStarted(String id) {
        providerDeadline = -1;
        if (id == null || id.isEmpty()) untrackedWork = true;
        else preparingTools.add(id);
    }
    synchronized void toolStarted(String id) {
        toolWork = true;
        progress();
        if (id != null) preparingTools.remove(id);
        if (id == null || id.isEmpty()) untrackedWork = true;
        else activeTools.add(id);
    }
    synchronized void toolFinished(String id) {
        // A result itself proves a tool ran, even if its call event was absent.
        toolWork = true;
        progress();
        if (id == null || id.isEmpty()) untrackedWork = true;
        else { activeTools.remove(id); preparingTools.remove(id); }
    }
    synchronized boolean hasProgress() { return hasReplayRisk() || !preparingTools.isEmpty(); }
    /** Only use after the caller has proved the event feed was fully drained. */
    synchronized boolean hasReplayRisk() { return work || hasToolWork(); }
    synchronized boolean hasToolWork() { return toolWork || untrackedWork || !activeTools.isEmpty(); }
    synchronized boolean fired() { return fired; }

    private void watch() {
        try {
            while (true) {
                Thread.sleep(100);
                synchronized (this) {
                    if (closed) return;
                    if (untrackedWork || !activeTools.isEmpty() || !preparingTools.isEmpty()) continue;
                    boolean terminal = !work && providerDeadline >= 0 && clock.now() >= providerDeadline;
                    boolean retryExpired = pending && firstRetry >= 0 && clock.now() - firstRetry >= timeout;
                    if (!terminal && !retryExpired) continue;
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
