package com.termant.app;

import java.util.concurrent.atomic.AtomicReference;

/** Non-blocking single-action claim, reentered only by the owning worker. */
final class ScreenActionGate {
    private final AtomicReference<Thread> owner = new AtomicReference<>();
    boolean tryClaim() { return owner.compareAndSet(null, Thread.currentThread()); }
    boolean ownedByCurrentThread() { return owner.get() == Thread.currentThread(); }
    void release() { owner.compareAndSet(Thread.currentThread(), null); }
}
