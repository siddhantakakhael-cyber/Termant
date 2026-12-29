package com.termant.app;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.k2fsa.sherpa.onnx.KeywordSpotter;
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/** One local recorder for wake spotting. The phone recognizer takes over after it is released. */
final class OfflineWake {
    interface Listener { void detected(String persona); void problem(String message); void stopped(); }
    private static final String PREFIX = "-epoch-12-avg-2-chunk-16-left-64";
    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean cancelled;
    private volatile AudioRecord recorder;
    private final Thread worker;
    OfflineWake(Context c, Listener listener) {
        context = c.getApplicationContext(); this.listener = listener;
        worker = new Thread(this::run, "termant-offline-hotword");
    }
    void start() { worker.start(); }
    void cancel() {
        cancelled = true;
        AudioRecord r = recorder;
        if (r != null) try { r.stop(); } catch (Exception ignored) { }
        worker.interrupt();
    }
    static HotwordPhrases phrases(Context context) throws IOException {
        return phrases(context, Config.hotwordPhrases(context));
    }
    static HotwordPhrases phrases(Context context, java.util.Map<String, String> entries) throws IOException {
        File dir = HotwordModel.directory(context);
        Set<String> tokens = new HashSet<>();
        try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                new FileInputStream(new File(dir, "tokens.txt")), StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                int space = line.lastIndexOf(' ');
                if (space > 0) tokens.add(line.substring(0, space));
            }
        }
        try (FileInputStream in = new FileInputStream(new File(dir, "bpe.model"))) {
            return HotwordPhrases.compile(new HotwordTokenizer(in, tokens), entries);
        }
    }
    /** Construct the same pinned native decoder for the recorder and recorded-audio tests. */
    static KeywordSpotter openSpotter(Context context, File keywords) {
        File dir = HotwordModel.directory(context);
        OnlineTransducerModelConfig transducer = new OnlineTransducerModelConfig();
        transducer.setEncoder(new File(dir, "encoder" + PREFIX + ".int8.onnx").getAbsolutePath());
        transducer.setDecoder(new File(dir, "decoder" + PREFIX + ".onnx").getAbsolutePath());
        transducer.setJoiner(new File(dir, "joiner" + PREFIX + ".int8.onnx").getAbsolutePath());
        OnlineModelConfig model = new OnlineModelConfig();
        model.setTransducer(transducer); model.setTokens(new File(dir, "tokens.txt").getAbsolutePath());
        model.setNumThreads(1); model.setModelType("zipformer2");
        KeywordSpotterConfig config = new KeywordSpotterConfig();
        config.setModelConfig(model); config.setKeywordsFile(keywords.getAbsolutePath());
        return new KeywordSpotter(null, config);
    }
    private void run() {
        AudioRecord audio = null;
        KeywordSpotter spotter = null;
        OnlineStream stream = null;
        File keywords = null;
        String persona = null, error = null;
        HotwordAudioRing ring = new HotwordAudioRing();
        try {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                throw new IOException("microphone permission needed");
            if (!HotwordModel.verified(context)) throw new IOException("offline hotword model missing or damaged");
            HotwordPhrases phrases = phrases(context);
            keywords = File.createTempFile("wake-keywords-", ".txt", context.getCacheDir());
            try (FileOutputStream out = new FileOutputStream(keywords)) { out.write(phrases.keywords.getBytes(StandardCharsets.UTF_8)); }
            spotter = openSpotter(context, keywords);
            stream = spotter.createStream("");
            int minimum = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minimum <= 0) throw new IOException("microphone unavailable");
            audio = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(minimum, 6400));
            if (audio.getState() != AudioRecord.STATE_INITIALIZED) throw new IOException("microphone unavailable");
            recorder = audio;
            if (cancelled) return;
            audio.startRecording();
            if (audio.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IOException("microphone busy");
            HotwordGate gate = new HotwordGate(Config.hotwordThreshold(context));
            long voiceAt = 0;
            short[] pcm = new short[1600];
            while (!cancelled) {
                int n = audio.read(pcm, 0, pcm.length);
                if (n < 0) { if (!cancelled) throw new IOException("microphone read failed"); break; }
                if (n == 0) continue;
                ring.add(pcm, 0, n);
                if (gate.speech(pcm, 0, n)) voiceAt = SystemClock.elapsedRealtime();
                float[] samples = new float[n];
                for (int i = 0; i < n; i++) samples[i] = pcm[i] / 32768f;
                stream.acceptWaveform(samples, 16000);
                while (!cancelled && spotter.isReady(stream)) {
                    spotter.decode(stream);
                    String found = spotter.getResult(stream).getKeyword();
                    if (!found.isEmpty()) {
                        spotter.reset(stream);
                        String target = phrases.personaFor(found);
                        long now = SystemClock.elapsedRealtime();
                        if (target != null && voiceAt > 0 && now - voiceAt < 1600 && gate.accept(now)) { persona = target; break; }
                    }
                }
                java.util.Arrays.fill(samples, 0);
                if (persona != null) break;
            }
            java.util.Arrays.fill(pcm, (short) 0);
        } catch (Exception | LinkageError | OutOfMemoryError e) {
            if (!cancelled) error = e.getMessage() == null ? "offline hotword unavailable" : e.getMessage();
        } finally {
            recorder = null;
            if (audio != null) { try { audio.stop(); } catch (Exception ignored) { } try { audio.release(); } catch (Exception ignored) { } }
            if (stream != null) try { stream.release(); } catch (Throwable ignored) { }
            if (spotter != null) try { spotter.release(); } catch (Throwable ignored) { }
            if (keywords != null) keywords.delete();
            ring.clear();
            final String found = persona, problem = error;
            main.post(() -> {
                if (!cancelled && found != null) listener.detected(found);
                else if (!cancelled && problem != null) listener.problem(problem);
                listener.stopped();
            });
        }
    }
}
