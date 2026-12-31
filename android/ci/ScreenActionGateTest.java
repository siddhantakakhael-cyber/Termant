package com.termant.app;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ScreenActionGateTest {
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
    public static void main(String[] args) throws Exception {
        ScreenActionGate gate = new ScreenActionGate();
        check(gate.tryClaim() && gate.ownedByCurrentThread(), "first owner");
        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean otherClaimed = new AtomicBoolean(true);
        Thread other = new Thread(() -> {
            otherClaimed.set(gate.tryClaim());
            gate.release(); // a non-owner must not clear the claim
            done.countDown();
        });
        other.start();
        check(done.await(1, TimeUnit.SECONDS) && !otherClaimed.get(), "second action must fail promptly");
        check(gate.ownedByCurrentThread(), "non-owner released claim");
        gate.release();
        check(gate.tryClaim(), "claim not released");
        gate.release();
        System.out.println("screen-action-gate=PASS");
    }
}
