package com.termant.app;

import java.util.Arrays;
import java.util.concurrent.Executor;

/**
 * Cancellable, single-result-at-a-time capture and decoding loop. No Android,
 * model, or microphone API is embedded here; adapters own those resources.
 * Samples and results never go to disk or a network. A stopped session cannot
 * deliver a queued callback. Decoder initialization and decoding run off-main.
 */
final class ScreenVoiceLoop {
    interface Input extends AutoCloseable {
        void start() throws Exception;
        int read(short[] target, int offset, int count) throws Exception;
        /** Must unblock read and be safe to call from another thread. */
        void cancel();
        @Override void close();
    }
    interface Decoder extends AutoCloseable {
        String decode(short[] audio) throws Exception;
        @Override void close();
    }
    interface Factory {
        Input openInput() throws Exception;
        Decoder openDecoder() throws Exception;
        /** Return a current safe screen marker, or null when actions are unavailable. */
        Object captureScreen() throws Exception;
    }
    interface Listener {
        void onText(String text, Object screenMarker);
        void onError(String errorType);
    }

    private final Factory factory;
    private final Executor callbacks;
    private final Listener listener;
    private volatile boolean stopped;
    private Input input;
    private Thread worker;
    private final Object lock = new Object();

    ScreenVoiceLoop(Factory factory, Executor callbacks, Listener listener) {
        this.factory = factory; this.callbacks = callbacks; this.listener = listener;
    }
    synchronized void start() {
        if (worker != null || stopped) throw new IllegalStateException("session already used");
        worker = new Thread(this::run, "screen-hindi-mic");
        worker.start();
    }
    void stop() {
        synchronized (lock) {
            stopped = true;
            if (input != null) input.cancel();
        }
        Thread thread;
        synchronized (this) { thread = worker; }
        if (thread != null) thread.interrupt();
    }
    private void deliver(Runnable r) {
        callbacks.execute(() -> { if (!stopped) r.run(); });
    }
    private void run() {
        Decoder decoder = null;
        short[] frame = new short[ScreenVoiceEndpoint.FRAME_SAMPLES];
        ScreenVoiceEndpoint endpoint = new ScreenVoiceEndpoint();
        try {
            if (stopped) return;
            decoder = factory.openDecoder();
            while (!stopped) {
                Input opened = factory.openInput();
                synchronized (lock) {
                    if (stopped) { opened.close(); break; }
                    input = opened;
                }
                short[] audio = null;
                Object utteranceScreen = null;
                boolean hadCandidate = false;
                try {
                    opened.start();
                    int filled = 0;
                    while (!stopped) {
                        int n = opened.read(frame, filled, frame.length - filled);
                        if (n <= 0 || n > frame.length - filled) throw new IllegalStateException("microphone read failed");
                        filled += n;
                        if (filled != frame.length) continue;
                        filled = 0;
                        audio = endpoint.accept(frame);
                        boolean candidate = endpoint.hasSpeechCandidate();
                        if (!hadCandidate && candidate) {
                            // Bind at speech onset, not after the user has finished:
                            // a screen transition during an utterance must invalidate it.
                            utteranceScreen = factory.captureScreen();
                        } else if (audio == null && !candidate) {
                            utteranceScreen = null; // transient or discarded long utterance
                        }
                        hadCandidate = candidate;
                        if (audio != null) break;
                    }
                } finally {
                    synchronized (lock) { if (input == opened) input = null; }
                    opened.close();
                }
                if (audio == null) continue;
                // Close the mic while decoding, so stale audio cannot be replayed
                // into a later screen command. A stop always invalidates the result.
                try {
                    if (!stopped) {
                        Object screen = utteranceScreen;
                        String text = decoder.decode(audio);
                        if (text != null && !text.trim().isEmpty()) {
                            String result = text.trim();
                            deliver(() -> listener.onText(result, screen));
                        }
                    }
                } finally { Arrays.fill(audio, (short) 0); }
            }
        } catch (Exception | LinkageError | OutOfMemoryError e) {
            if (!stopped) {
                String errorType = e.getClass().getSimpleName();
                deliver(() -> listener.onError(errorType));
            }
        } finally {
            Arrays.fill(frame, (short) 0);
            endpoint.reset();
            if (decoder != null) decoder.close();
        }
    }
}
