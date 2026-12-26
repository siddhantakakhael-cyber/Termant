package com.termant.app;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.SpeechRecognizer;
import android.util.Log;

import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;

import java.io.File;
import java.util.ArrayList;

/** Shared local recognizer for Termant dictation and the separate screen controller. */
final class NemotronMic implements Mic {
    private static final Object ENGINE_LOCK = new Object();
    private final Context context;
    private final boolean continuous;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean cancelled, finishing;
    private volatile AudioRecord recorder;
    private int generation;

    NemotronMic(Context context, boolean continuous) {
        this.context = context.getApplicationContext();
        this.continuous = continuous;
    }

    @Override public synchronized void listen(final RecognitionListener listener) {
        cancel();
        cancelled = false;
        finishing = false;
        final int turn = ++generation;
        new Thread(() -> {
            synchronized (ENGINE_LOCK) { run(listener, turn); }
        }, "offline-speech").start();
    }

    private boolean current(int turn) { synchronized (this) { return !cancelled && generation == turn; } }
    private void post(int turn, Runnable r) { main.post(() -> { if (current(turn)) r.run(); }); }
    private void run(RecognitionListener listener, int turn) {
        if (!current(turn)) return;
        OnlineRecognizer recognizer = null;
        OnlineStream stream = null;
        AudioRecord rec = null;
        try {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                post(turn, () -> listener.onError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS));
                return;
            }
            if (!NemotronModel.installed(context)) throw new IllegalStateException("offline speech model missing");
            File dir = NemotronModel.dir(context);
            OnlineTransducerModelConfig transducer = new OnlineTransducerModelConfig();
            transducer.setEncoder(new File(dir, "encoder.int8.onnx").getAbsolutePath());
            transducer.setDecoder(new File(dir, "decoder.int8.onnx").getAbsolutePath());
            transducer.setJoiner(new File(dir, "joiner.int8.onnx").getAbsolutePath());
            OnlineModelConfig model = new OnlineModelConfig();
            model.setTransducer(transducer);
            model.setTokens(new File(dir, "tokens.txt").getAbsolutePath());
            model.setNumThreads(2);
            model.setModelType("nemo_transducer");
            OnlineRecognizerConfig config = new OnlineRecognizerConfig();
            config.setModelConfig(model);
            recognizer = new OnlineRecognizer(null, config);
            if (!current(turn)) return;
            stream = recognizer.createStream("");
            stream.setOption("language", "auto");
            int min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) throw new IllegalStateException("microphone unavailable");
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 16000));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("microphone unavailable");
            recorder = rec;
            if (!current(turn)) return;
            rec.startRecording();
            if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException("microphone busy");
            post(turn, () -> listener.onReadyForSpeech(new Bundle()));
            short[] pcm = new short[1600];
            String last = "";
            while (current(turn) && !finishing) {
                int n = rec.read(pcm, 0, pcm.length);
                if (n < 0) { if (current(turn)) throw new IllegalStateException("microphone read error"); break; }
                if (n == 0) continue;
                float[] samples = new float[n];
                for (int i = 0; i < n; i++) samples[i] = pcm[i] / 32768f;
                stream.acceptWaveform(samples, 16000);
                while (recognizer.isReady(stream) && current(turn)) recognizer.decode(stream);
                if (!current(turn)) break;
                String text = recognizer.getResult(stream).getText().trim();
                if (!text.equals(last)) {
                    last = text;
                    final String partial = text;
                    post(turn, () -> listener.onPartialResults(bundle(partial)));
                }
                if (recognizer.isEndpoint(stream)) {
                    if (!text.isEmpty()) {
                        final String result = text;
                        post(turn, () -> { listener.onEndOfSpeech(); listener.onResults(bundle(result)); });
                        if (!continuous) return;
                    }
                    recognizer.reset(stream);
                    last = "";
                }
            }
            if (finishing && current(turn)) {
                stream.inputFinished();
                while (recognizer.isReady(stream) && current(turn)) recognizer.decode(stream);
                final String text = recognizer.getResult(stream).getText().trim();
                post(turn, () -> listener.onResults(bundle(text)));
            }
        } catch (Throwable e) {
            Log.w("Termant", "offline speech could not start: " + e.getClass().getSimpleName());
            post(turn, () -> listener.onError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY));
        } finally {
            if (rec != null) {
                try { rec.stop(); } catch (Exception ignored) { }
                try { rec.release(); } catch (Exception ignored) { }
                if (recorder == rec) recorder = null;
            }
            if (stream != null) try { stream.release(); } catch (Throwable ignored) { }
            if (recognizer != null) try { recognizer.release(); } catch (Throwable ignored) { }
        }
    }

    private static Bundle bundle(String text) {
        Bundle b = new Bundle();
        ArrayList<String> words = new ArrayList<>();
        words.add(text);
        b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, words);
        return b;
    }
    @Override public void finish() { finishing = true; }
    @Override public synchronized void cancel() {
        cancelled = true;
        ++generation;
        AudioRecord rec = recorder;
        if (rec != null) try { rec.stop(); } catch (Exception ignored) { }
    }
    @Override public void destroy() { cancel(); }
}
