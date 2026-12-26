package com.termant.app;

import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Loopback-only protocol test: no Android, SMS or screen actions. */
public final class ClientLivenessTest {
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
    private static void run(int mode) throws Exception {
        try (ServerSocket listener = new ServerSocket(0);
             Socket client = new Socket("127.0.0.1", listener.getLocalPort());
             Socket accepted = listener.accept()) {
            CountDownLatch watching = new CountDownLatch(1), finish = new CountDownLatch(1);
            AtomicBoolean cancelled = new AtomicBoolean();
            AtomicReference<Throwable> error = new AtomicReference<>();
            Thread request = new Thread(() -> {
                try (ClientLiveness ignored = new ClientLiveness(accepted, accepted.getInputStream(), Thread.currentThread())) {
                    watching.countDown();
                    finish.await();
                } catch (InterruptedException e) {
                    cancelled.set(true);
                } catch (Exception e) {
                    error.set(e);
                }
            });
            request.start();
            check(watching.await(3, TimeUnit.SECONDS), "watcher not started");
            if (mode == 0) {
                // An open client remains valid across a socket timeout.
                Thread.sleep(700);
                check(!cancelled.get(), "live client was cancelled");
                finish.countDown();
            } else if (mode == 1) {
                client.close();
            } else {
                client.getOutputStream().write(42);
                client.getOutputStream().flush();
            }
            request.join(3000);
            check(!request.isAlive(), "request did not finish");
            check(error.get() == null, "watcher error: " + error.get());
            check(cancelled.get() == (mode != 0), "wrong disconnect decision");
        }
    }
    public static void main(String[] args) throws Exception {
        run(0); run(1); run(2);
        System.out.println("client-liveness=PASS (loopback close, unexpected input and normal completion)");
    }
}
