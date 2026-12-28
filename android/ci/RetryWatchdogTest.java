package com.termant.app;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class RetryWatchdogTest {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static void waitFor(AtomicInteger value, int expected) throws Exception {
        long until = System.nanoTime() + 2_000_000_000L;
        while (value.get() != expected && System.nanoTime() < until) Thread.sleep(10);
        check(value.get() == expected, "timeout callback: " + value.get());
    }
    public static void main(String[] args) throws Exception {
        AtomicLong now = new AtomicLong(1000); AtomicInteger fires = new AtomicInteger();
        RetryWatchdog idle = new RetryWatchdog(9000, now::get, fires::incrementAndGet);
        now.set(100000); Thread.sleep(150); check(fires.get() == 0, "no retry must not time out"); idle.close();
        now.set(1000);
        RetryWatchdog stalled = new RetryWatchdog(9000, now::get, fires::incrementAndGet);
        check(stalled.retry() == 10000, "deadline"); now.set(9000); stalled.attempting();
        now.set(10001); waitFor(fires, 1);
        check(stalled.fired(), "stalled retry should fire even if a new try never produces output"); stalled.close();
        now.set(0); fires.set(0);
        RetryWatchdog thinking = new RetryWatchdog(100, now::get, fires::incrementAndGet);
        thinking.retry(); thinking.reasoning(); now.set(1000); Thread.sleep(150);
        check(fires.get() == 0, "new reasoning is progress");
        check(thinking.retry() == 1100, "new retry gets a fresh budget after reasoning"); thinking.close();
        now.set(0);
        RetryWatchdog active = new RetryWatchdog(100, now::get, fires::incrementAndGet);
        active.retry(); active.progress(); now.set(1000); Thread.sleep(150);
        check(fires.get() == 0 && active.hasProgress(), "progress clears the old retry");
        active.retry(); now.set(1101); waitFor(fires, 1);
        check(active.hasProgress(), "later timeout must retain work marker to prevent replay"); active.close();
        now.set(0); fires.set(0);
        RetryWatchdog tool = new RetryWatchdog(100, now::get, fires::incrementAndGet);
        tool.toolStarted("a"); tool.toolStarted("b");
        check(tool.retry() == 0, "no timeout while tools run"); tool.toolFinished("a");
        check(tool.retry() == 0, "one completed tool must not hide another"); tool.toolFinished("b");
        tool.retry(); now.set(101); waitFor(fires, 1);
        check(tool.hasProgress(), "finished tool must still prevent replay"); tool.close();
        now.set(0); fires.set(0);
        RetryWatchdog preparing = new RetryWatchdog(100, now::get, fires::incrementAndGet);
        preparing.toolInputStarted("input");
        check(preparing.hasProgress() && !preparing.hasReplayRisk(), "unexecuted input must not count as completed work");
        check(preparing.retry() == 0, "never interrupt input preparation while live");
        preparing.toolStarted("input");
        check(preparing.hasReplayRisk(), "called tool must block replay");
        preparing.close();
        RetryWatchdog unknown = new RetryWatchdog(100, now::get, fires::incrementAndGet);
        unknown.toolStarted(""); unknown.toolFinished("");
        check(unknown.retry() == 0, "unknown tool cannot be proven finished"); unknown.close();
        now.set(0); fires.set(0);
        RetryWatchdog rejected = new RetryWatchdog(9000, now::get, fires::incrementAndGet);
        rejected.providerRejected(); now.set(799); Thread.sleep(150);
        check(fires.get() == 0, "provider error grace must preserve multiline details");
        now.set(801); waitFor(fires, 1); rejected.close();
        now.set(0); fires.set(0);
        RetryWatchdog rejectedWithWork = new RetryWatchdog(9000, now::get, fires::incrementAndGet);
        rejectedWithWork.providerRejected(); rejectedWithWork.toolStarted("call"); now.set(1000); Thread.sleep(150);
        check(fires.get() == 0, "provider error must not interrupt tool execution"); rejectedWithWork.close();
        now.set(0); fires.set(0);
        RetryWatchdog rejectedWithAnswer = new RetryWatchdog(9000, now::get, fires::incrementAndGet);
        rejectedWithAnswer.providerRejected(); rejectedWithAnswer.progress(); now.set(1000); Thread.sleep(150);
        check(fires.get() == 0, "provider error must not interrupt displayed progress"); rejectedWithAnswer.close();
        RetryWatchdog stopped = new RetryWatchdog(100, now::get, fires::incrementAndGet);
        stopped.retry(); stopped.close(); now.set(1000); Thread.sleep(150);
        check(fires.get() == 0 && !stopped.fired(), "closed watchdog must not fire");
        // A genuine blocked pipe: timeout must unblock the reader without another byte.
        Process child = new ProcessBuilder("sh", "-c", "echo retry; exec sleep 30").start();
        java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(child.getInputStream()));
        check("retry".equals(in.readLine()), "fake retry line");
        RetryWatchdog live = new RetryWatchdog(200, () -> System.nanoTime() / 1000000, child::destroyForcibly);
        live.retry();
        long started = System.nanoTime();
        in.read(); // waits for EOF; no further output is written
        child.waitFor(); live.close();
        check(live.fired() && (System.nanoTime() - started) < 3_000_000_000L, "silent pipe timeout");
        System.out.println("RetryWatchdogTest PASS");
    }
}
