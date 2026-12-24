package com.termant.app;

/** Bounded, interruptible wait for screen events. Stores no screen content. */
final class ScreenEventMonitor {
    interface Clock { long now(); }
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
