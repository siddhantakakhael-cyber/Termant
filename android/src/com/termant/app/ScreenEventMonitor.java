package com.termant.app;

/** Bounded, interruptible wait for screen events. Stores no screen content. */
final class ScreenEventMonitor {
    interface Clock { long now(); }
    interface Probe { int screenHash(); }
    static final class Result {
        final long elapsed;
        final boolean quiet, changed;
        Result(long elapsed, boolean quiet, boolean changed) {
            this.elapsed = elapsed; this.quiet = quiet; this.changed = changed;
        }
    }

    private final Clock clock;
    private long generation, lastEvent;

    ScreenEventMonitor(Clock clock) { this.clock = clock; }

    synchronized void signal() {
        lastEvent = clock.now();
        generation++;
        notifyAll();
    }

    synchronized long generation() { return generation; }

    /** Handles an event arriving between a screen read and the call to await. */
    synchronized boolean await(long seen, long deadline) throws InterruptedException {
        if (Thread.interrupted()) throw new InterruptedException();
        while (generation == seen) {
            long remaining = deadline - clock.now();
            if (remaining <= 0) return false;
            wait(remaining);
        }
        if (Thread.interrupted()) throw new InterruptedException();
        return clock.now() < deadline;
    }

    /**
     * Observe a changed screen before settling. An event may arrive before or
     * during the probe, so snapshot its generation first. Never wait beyond the
     * action's budget; no event or an unavailable baseline is not a transition.
     */
    Result settleAfter(int before, long capMs, long quietMs, Probe probe) throws InterruptedException {
        final long start = clock.now();
        final long deadline = start + Math.max(0, capMs);
        while (true) {
            if (Thread.interrupted()) throw new InterruptedException();
            long seen = generation();
            int current = probe.screenHash();
            long now = clock.now();
            if (before != 0 && current != before) {
                Result settled = settle(Math.max(0, deadline - now), quietMs);
                return new Result(clock.now() - start, settled.quiet, true);
            }
            if (now >= deadline || !await(seen, deadline))
                return new Result(clock.now() - start, false, false);
        }
    }

    /** Wait for a quiet interval or the overall deadline; no periodic polling. */
    synchronized Result settle(long capMs, long quietMs) throws InterruptedException {
        if (Thread.interrupted()) throw new InterruptedException();
        final long start = clock.now();
        final long deadline = start + Math.max(0, capMs);
        final long firstGeneration = generation;
        final long quietPeriod = Math.max(0, quietMs);
        while (true) {
            if (Thread.interrupted()) throw new InterruptedException();
            long now = clock.now();
            boolean changed = generation != firstGeneration;
            long quietSince = changed ? lastEvent : start;
            long quietRemaining = quietPeriod - (now - quietSince);
            long overallRemaining = deadline - now;
            if (quietRemaining <= 0 || overallRemaining <= 0)
                return new Result(now - start, quietRemaining <= 0, changed);
            wait(Math.min(quietRemaining, overallRemaining));
        }
    }
}
