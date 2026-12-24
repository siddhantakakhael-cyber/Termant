package com.termant.app;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Host-side tests use synthetic events, not screen contents or Android UI. */
public final class ScreenEventMonitorTest {
    private static long now() { return System.nanoTime() / 1000000L; }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
    public static void main(String[] args) throws Exception {
        ScreenEventMonitor events = new ScreenEventMonitor(ScreenEventMonitorTest::now);
        long seen = events.generation();
        events.signal();
        check(events.await(seen, now() + 100), "event between read and wait was lost");
        check(!events.await(events.generation(), now() + 30), "event timeout failed");
        long beforeLateEvent = events.generation();
        events.signal();
        check(!events.await(beforeLateEvent, now() - 1), "late event must not exceed deadline");
        Thread.currentThread().interrupt();
        try {
            events.await(beforeLateEvent, now() + 100);
            throw new AssertionError("cancelled event wait returned normally");
        } catch (InterruptedException expected) { }
        ScreenEventMonitor.Result quiet = events.settle(500, 30);
        check(quiet.quiet && !quiet.changed && quiet.elapsed >= 30, "quiet screen not settled");
        ScreenEventMonitor.Result capped = events.settle(0, 30);
        check(!capped.quiet && !capped.changed, "zero deadline must return immediately");
        ScreenEventMonitor.Result shortCap = events.settle(50, 200);
        check(!shortCap.quiet && !shortCap.changed && shortCap.elapsed >= 50
                && shortCap.elapsed < 1000, "quiet wait must obey cap");
        Thread.currentThread().interrupt();
        try {
            events.settle(0, 30);
            throw new AssertionError("cancelled settle returned normally");
        } catch (InterruptedException expected) { }

        CountDownLatch starting = new CountDownLatch(1);
        // The clock runs while settle holds the monitor; signal then cannot
        // overtake the start, even on a heavily loaded CI runner.
        ScreenEventMonitor settleEvents = new ScreenEventMonitor(() -> { starting.countDown(); return now(); });
        AtomicReference<ScreenEventMonitor.Result> result = new AtomicReference<>();
        Thread waiter = new Thread(() -> {
            try { result.set(settleEvents.settle(1000, 200)); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        waiter.start();
        check(starting.await(1, TimeUnit.SECONDS), "settle did not start");
        settleEvents.signal();
        waiter.join(2000);
        check(!waiter.isAlive() && result.get() != null && result.get().quiet
                && result.get().changed && result.get().elapsed >= 200,
                "event should restart the quiet interval");

        long beforeEvent = events.generation();
        CountDownLatch awaiting = new CountDownLatch(1);
        AtomicBoolean observed = new AtomicBoolean(false);
        Thread notified = new Thread(() -> {
            awaiting.countDown();
            try { observed.set(events.await(beforeEvent, now() + 5000)); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        notified.start();
        check(awaiting.await(1, TimeUnit.SECONDS), "event wait did not start");
        events.signal();
        notified.join(1000);
        check(!notified.isAlive() && observed.get(), "new event did not wake waiter");

        CountDownLatch ready = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean(false);
        Thread cancelled = new Thread(() -> {
            ready.countDown();
            try { events.settle(10000, 10000); }
            catch (InterruptedException e) { interrupted.set(true); }
        });
        cancelled.start();
        check(ready.await(1, TimeUnit.SECONDS), "interrupt test did not start");
        cancelled.interrupt();
        cancelled.join(1000);
        check(!cancelled.isAlive() && interrupted.get(), "interruption must stop wait");
        System.out.println("screen-event-monitor=PASS (synthetic events, bounded wait, cancellation)");
    }
}
