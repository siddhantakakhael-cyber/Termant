package com.termant.app;

import android.content.Context;
import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.GenerationConfig;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/** Supertonic 3 inference on the phone. No reply text leaves the device here. */
final class OfflineReplyVoice {
    interface Guard { boolean current(); }
    // All native access is serialized by ENGINE. Each lease is opened/closed
    // on one worker, but the verified native model survives between leases.
    private static final ReentrantLock ENGINE = new ReentrantLock();
    private static volatile OfflineTts cached;
    private static final java.util.concurrent.atomic.AtomicBoolean evictionRequested = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicLong evictionEpoch = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicBoolean warming = new java.util.concurrent.atomic.AtomicBoolean();
    private static final long MAX_BYTES = 64L * 1024 * 1024;
    private OfflineReplyVoice() { }

    static File synthesize(Context c, String text, String persona, Guard guard) throws Exception {
        try (Engine engine = open(c, guard)) { return engine.synthesize(text, persona, guard); }
    }

    /** Best-effort background preload; does not download a model or touch the mic. */
    static void prewarm(Context context) {
        Context app = context.getApplicationContext();
        if (!OfflineReplyModel.present(app) || (cached != null && !evictionRequested.get())
                || !warming.compareAndSet(false, true)) return;
        final long epoch = evictionEpoch.get();
        new Thread(() -> {
            try (Engine ignored = open(app, () -> evictionEpoch.get() == epoch)) { }
            catch (Exception | LinkageError | OutOfMemoryError e) {
                android.util.Log.w("Termant", "offline voice preload unavailable: " + e.getClass().getSimpleName());
            } finally { warming.set(false); }
        }, "termant-voice-preload").start();
    }

    /** Invalidate safely even while another worker is synthesizing; never block the UI. */
    static void evict() {
        evictionEpoch.incrementAndGet();
        evictionRequested.set(true);
        new Thread(() -> {
            ENGINE.lock();
            try { applyEviction(); } finally { ENGINE.unlock(); }
        }, "termant-voice-evict").start();
    }

    // Caller owns ENGINE. A pending eviction also prevents reuse after model replacement.
    private static void applyEviction() {
        if (!evictionRequested.getAndSet(false)) return;
        OfflineTts old = cached;
        cached = null;
        if (old != null) old.release();
    }

    /** Open and close on the same worker thread; inference stays serialized. */
    static Engine open(Context c, Guard guard) throws Exception {
        while (true) {
            if (!guard.current()) throw new InterruptedException();
            if (ENGINE.tryLock(200, TimeUnit.MILLISECONDS)) break;
        }
        OfflineTts tts = null;
        boolean ok = false;
        try {
            applyEviction();
            if (!guard.current()) throw new InterruptedException();
            if (cached != null && !OfflineReplyModel.present(c)) {
                evictionRequested.set(true);
                applyEviction();
            }
            if (cached != null) {
                Engine result = new Engine(c.getApplicationContext(), cached);
                ok = true;
                return result;
            }
            if (!OfflineReplyModel.verified(c)) throw new IOException("offline voice model failed verification");
            if (!guard.current()) throw new InterruptedException();
            File dir = OfflineReplyModel.dir(c);
            OfflineTtsSupertonicModelConfig supertonic = new OfflineTtsSupertonicModelConfig();
            supertonic.setDurationPredictor(path(dir, "duration_predictor.int8.onnx"));
            supertonic.setTextEncoder(path(dir, "text_encoder.int8.onnx"));
            supertonic.setVectorEstimator(path(dir, "vector_estimator.int8.onnx"));
            supertonic.setVocoder(path(dir, "vocoder.int8.onnx"));
            supertonic.setTtsJson(path(dir, "tts.json"));
            supertonic.setUnicodeIndexer(path(dir, "unicode_indexer.bin"));
            supertonic.setVoiceStyle(path(dir, "voice.bin"));
            OfflineTtsModelConfig model = new OfflineTtsModelConfig();
            model.setSupertonic(supertonic);
            model.setNumThreads(2);
            OfflineTtsConfig config = new OfflineTtsConfig();
            config.setModel(model);
            tts = new OfflineTts(null, config);
            if (!guard.current()) throw new InterruptedException();
            cached = tts;
            Engine result = new Engine(c.getApplicationContext(), cached);
            ok = true;
            return result;
        } finally {
            if (!ok) {
                try { if (tts != null) tts.release(); }
                finally { ENGINE.unlock(); }
            }
        }
    }

    /** A lease on the cached model; callers close it on the thread that opened it. */
    static final class Engine implements AutoCloseable {
        private final Context context;
        private OfflineTts tts;
        private boolean broken;
        Engine(Context context, OfflineTts tts) { this.context = context; this.tts = tts; }

        File synthesize(String text, String persona, Guard guard) throws Exception {
            if (tts == null) throw new IOException("offline engine closed");
            if (!guard.current()) throw new InterruptedException();
            File output = File.createTempFile("reply-offline-", ".wav", context.getCacheDir());
            boolean ok = false;
            try {
                int rate = 0;
                long bytes = 0;
                boolean audible = false;
                try (RandomAccessFile wav = new RandomAccessFile(output, "rw")) {
                    wav.setLength(0); wav.write(new byte[44]);
                    for (String part : ReplyVoiceText.chunks(text, 180)) {
                        if (!guard.current()) throw new InterruptedException();
                        if (part.trim().isEmpty()) continue;
                        GenerationConfig generation = new GenerationConfig();
                        generation.setSid(PersonaVoice.feminine(persona) ? 0 : 5);
                        generation.setNumSteps(5);
                        generation.setSpeed(1.0f);
                        generation.setExtra(Collections.singletonMap("lang", ReplyVoiceText.language(part)));
                        GeneratedAudio audio = tts.generateWithConfigAndCallback(part, generation,
                                samples -> guard.current() ? 1 : 0);
                        if (!guard.current()) throw new InterruptedException();
                        float[] samples = audio.getSamples();
                        int sampleRate = audio.getSampleRate();
                        if (sampleRate < 8000 || sampleRate > 48000 || samples == null || samples.length == 0
                                || (rate != 0 && sampleRate != rate)) throw new IOException("invalid offline audio");
                        rate = sampleRate;
                        bytes += (long) samples.length * 2;
                        if (bytes > MAX_BYTES) throw new IOException("offline audio too large");
                        byte[] pcm = new byte[samples.length * 2];
                        for (int i = 0; i < samples.length; i++) {
                            float f = samples[i];
                            if (Float.isNaN(f) || Float.isInfinite(f)) throw new IOException("invalid offline samples");
                            if (Math.abs(f) > 0.001f) audible = true;
                            int sample = (int) (Math.max(-1f, Math.min(1f, f)) * 32767);
                            pcm[2 * i] = (byte) sample; pcm[2 * i + 1] = (byte) (sample >> 8);
                        }
                        wav.write(pcm);
                    }
                    if (!audible || bytes == 0 || rate == 0) throw new IOException("empty offline audio");
                    wav.seek(0); header(wav, rate, (int) bytes);
                }
                if (!guard.current()) throw new InterruptedException();
                ok = true;
                return output;
            } catch (Exception | LinkageError | OutOfMemoryError e) {
                // A cancelled utterance or failed inference must not leave a
                // potentially inconsistent native instance in the cache.
                broken = true;
                throw e;
            } finally { if (!ok) output.delete(); }
        }

        @Override public void close() {
            OfflineTts previous = tts;
            if (previous == null) return;
            tts = null;
            try {
                if (broken) evictionRequested.set(true);
                applyEviction();
            } finally { ENGINE.unlock(); }
        }
    }

    private static String path(File dir, String name) { return new File(dir, name).getAbsolutePath(); }
    private static void le16(RandomAccessFile out, int v) throws IOException { out.write(v); out.write(v >> 8); }
    private static void le32(RandomAccessFile out, int v) throws IOException { le16(out, v); le16(out, v >> 16); }
    private static void header(RandomAccessFile out, int rate, int size) throws IOException {
        out.writeBytes("RIFF"); le32(out, size + 36); out.writeBytes("WAVEfmt "); le32(out, 16);
        le16(out, 1); le16(out, 1); le32(out, rate); le32(out, rate * 2);
        le16(out, 2); le16(out, 16); out.writeBytes("data"); le32(out, size);
    }
}
