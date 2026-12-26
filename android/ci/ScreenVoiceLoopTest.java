package com.termant.app;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Deterministic fake audio/decoder. No Android microphone or model is involved. */
public final class ScreenVoiceLoopTest {
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
    private static void await(CountDownLatch latch, String why) throws Exception {
        check(latch.await(3, TimeUnit.SECONDS), why);
    }
    private static class FakeInput implements ScreenVoiceLoop.Input {
        final CountDownLatch closed = new CountDownLatch(1);
        final AtomicBoolean cancelled = new AtomicBoolean();
        int cursor;
        @Override public void start() { }
        @Override public int read(short[] out, int offset, int count) throws Exception {
            // 3 voiced frames, then 19 quiet frames; return partial frames too.
            if (cursor >= 22 * ScreenVoiceEndpoint.FRAME_SAMPLES) {
                while (!cancelled.get()) Thread.sleep(10);
                return -1;
            }
            int n = Math.min(count, 73);
            for (int i = 0; i < n; i++) out[offset + i] = (short) (cursor++ < 3 * ScreenVoiceEndpoint.FRAME_SAMPLES ? 1200 : 0);
            return n;
        }
        @Override public void cancel() { cancelled.set(true); }
        @Override public void close() { cancelled.set(true); closed.countDown(); }
    }
    public static void main(String[] args) throws Exception {
        Queue<Runnable> callbacks = new ConcurrentLinkedQueue<>();
        AtomicInteger decoded = new AtomicInteger(), delivered = new AtomicInteger(), errors = new AtomicInteger();
        CountDownLatch decodedOnce = new CountDownLatch(1), decoderClosed = new CountDownLatch(1);
        FakeInput first = new FakeInput();
        AtomicInteger inputs = new AtomicInteger();
        ScreenVoiceLoop.Factory factory = new ScreenVoiceLoop.Factory() {
            @Override public ScreenVoiceLoop.Input openInput() {
                return inputs.getAndIncrement() == 0 ? first : new FakeInput() {
                    @Override public int read(short[] out, int offset, int count) throws Exception {
                        while (!cancelled.get()) Thread.sleep(10);
                        return -1;
                    }
                };
            }
            @Override public Object captureScreen() { return "fixture"; }
            @Override public ScreenVoiceLoop.Decoder openDecoder() {
                return new ScreenVoiceLoop.Decoder() {
                    @Override public String decode(short[] audio) {
                        check(first.closed.getCount() == 0, "microphone still held during decode");
                        check(audio.length == 22 * ScreenVoiceEndpoint.FRAME_SAMPLES, "wrong captured audio length");
                        decoded.incrementAndGet(); decodedOnce.countDown();
                        return "खोलो सेटिंग्स";
                    }
                    @Override public void close() { decoderClosed.countDown(); }
                };
            }
        };
        ScreenVoiceLoop.Listener listener = new ScreenVoiceLoop.Listener() {
            @Override public void onText(String text, Object marker) { delivered.incrementAndGet(); }
            @Override public void onError(String type) { errors.incrementAndGet(); }
        };
        ScreenVoiceLoop loop = new ScreenVoiceLoop(factory, callbacks::add, listener);
        loop.start(); await(decodedOnce, "audio not decoded");
        // Wait until the callback has been queued, then stop before it can execute.
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (callbacks.isEmpty() && System.nanoTime() < until) Thread.yield();
        check(!callbacks.isEmpty(), "result not queued");
        loop.stop(); await(decoderClosed, "decoder not closed");
        Runnable r; while ((r = callbacks.poll()) != null) r.run();
        check(decoded.get() == 1 && delivered.get() == 0 && errors.get() == 0, "stale callback delivered after stop");
        try { loop.start(); throw new AssertionError("stopped loop restarted"); }
        catch (IllegalStateException expected) { }

        CountDownLatch result = new CountDownLatch(1), finished = new CountDownLatch(1);
        AtomicInteger opened = new AtomicInteger();
        AtomicInteger screenGeneration = new AtomicInteger();
        ScreenVoiceLoop good = new ScreenVoiceLoop(new ScreenVoiceLoop.Factory() {
            @Override public ScreenVoiceLoop.Input openInput() {
                return opened.getAndIncrement() == 0 ? new FakeInput() {
                    @Override public int read(short[] out, int offset, int count) throws Exception {
                        if (cursor >= 3 * ScreenVoiceEndpoint.FRAME_SAMPLES) screenGeneration.set(1);
                        return super.read(out, offset, count);
                    }
                } : new FakeInput() {
                    @Override public int read(short[] out, int offset, int count) throws Exception {
                        while (!cancelled.get()) Thread.sleep(10);
                        return -1;
                    }
                };
            }
            @Override public Object captureScreen() { return "screen-" + screenGeneration.get(); }
            @Override public ScreenVoiceLoop.Decoder openDecoder() {
                return new ScreenVoiceLoop.Decoder() {
                    @Override public String decode(short[] audio) { return "  सेटिंग्स खोलो  "; }
                    @Override public void close() { finished.countDown(); }
                };
            }
        }, Runnable::run, new ScreenVoiceLoop.Listener() {
            @Override public void onText(String text, Object marker) {
                check(text.equals("सेटिंग्स खोलो") && marker.equals("screen-0") && screenGeneration.get() == 1,
                        "marker must describe speech onset, not the later screen");
                result.countDown();
            }
            @Override public void onError(String type) { throw new AssertionError("unexpected error: " + type); }
        });
        good.start(); await(result, "valid result not delivered"); good.stop(); await(finished, "decoder not released");

        CountDownLatch error = new CountDownLatch(1);
        ScreenVoiceLoop bad = new ScreenVoiceLoop(new ScreenVoiceLoop.Factory() {
            @Override public ScreenVoiceLoop.Input openInput() { throw new AssertionError("must not capture"); }
            @Override public ScreenVoiceLoop.Decoder openDecoder() throws Exception { throw new Exception("bad model"); }
            @Override public Object captureScreen() { return null; }
        }, Runnable::run, new ScreenVoiceLoop.Listener() {
            @Override public void onText(String text, Object marker) { throw new AssertionError("unexpected text"); }
            @Override public void onError(String type) { error.countDown(); }
        });
        bad.start(); await(error, "decoder error was silent"); bad.stop();
        System.out.println("PASS screen voice capture loop (fake audio and decoder)");
    }
}
