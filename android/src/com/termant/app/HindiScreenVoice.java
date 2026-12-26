package com.termant.app;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.util.Log;

import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;

import java.io.File;
import java.util.Arrays;
import java.util.concurrent.locks.ReentrantLock;

/** Offline Hindi-only audio adapters; never uses a speech service, beep, or network. */
final class HindiScreenVoice implements ScreenVoiceLoop.Factory {
    private static final ReentrantLock ENGINE = new ReentrantLock();
    private final Context context;
    HindiScreenVoice(Context context) { this.context = context.getApplicationContext(); }

    static final class Marker {
        final ScreenService screen;
        final long generation;
        final int hash;
        Marker(ScreenService screen, long generation, int hash) {
            this.screen = screen; this.generation = generation; this.hash = hash;
        }
        boolean matches(ScreenService current) {
            if (screen != current || current == null || generation != current.screenEventGeneration()) return false;
            return ScreenSafety.sameSnapshot(hash, current.screenHash()) && generation == current.screenEventGeneration();
        }
    }

    @Override public Object captureScreen() {
        ScreenService screen = ScreenService.get();
        if (screen == null || MainActivity.isOnScreen()) return null;
        long generation = screen.screenEventGeneration();
        int hash = screen.screenHash();
        if (hash == 0 || generation != screen.screenEventGeneration()) return null;
        return new Marker(screen, generation, hash);
    }

    @Override public ScreenVoiceLoop.Decoder openDecoder() throws Exception {
        ENGINE.lockInterruptibly();
        try {
            File dir = IndicScreenModel.directory(context.getFilesDir());
            if (!IndicScreenModel.verified(dir, IndicScreenModel.FILES))
                throw new IllegalStateException("Hindi model is absent or failed verification");
            OfflineNemoEncDecCtcModelConfig nemo = new OfflineNemoEncDecCtcModelConfig();
            nemo.setModel(new File(dir, "model.int8.onnx").getAbsolutePath());
            OfflineModelConfig model = new OfflineModelConfig();
            model.setNemo(nemo);
            model.setTokens(new File(dir, "tokens.txt").getAbsolutePath());
            model.setNumThreads(2);
            OfflineRecognizerConfig config = new OfflineRecognizerConfig();
            config.setModelConfig(model);
            final OfflineRecognizer recognizer = new OfflineRecognizer(null, config);
            return new ScreenVoiceLoop.Decoder() {
                @Override public String decode(short[] audio) {
                    float[] samples = new float[audio.length];
                    for (int i = 0; i < audio.length; i++) samples[i] = audio[i] / 32768f;
                    OfflineStream stream = null;
                    try {
                        stream = recognizer.createStream();
                        stream.acceptWaveform(samples, ScreenVoiceEndpoint.SAMPLE_RATE);
                        recognizer.decode(stream);
                        return recognizer.getResult(stream).getText();
                    } finally {
                        Arrays.fill(samples, 0f);
                        if (stream != null) stream.release();
                    }
                }
                @Override public void close() {
                    try { recognizer.release(); } finally { ENGINE.unlock(); }
                }
            };
        } catch (Exception | LinkageError | OutOfMemoryError e) {
            ENGINE.unlock();
            throw e;
        }
    }

    @Override public ScreenVoiceLoop.Input openInput() {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            throw new IllegalStateException("microphone permission missing");
        int min = AudioRecord.getMinBufferSize(ScreenVoiceEndpoint.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) throw new IllegalStateException("microphone unavailable");
        AudioRecord recorder = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                ScreenVoiceEndpoint.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 6400));
        if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
            recorder.release(); throw new IllegalStateException("microphone unavailable");
        }
        return new ScreenVoiceLoop.Input() {
            private boolean cancelled, closed;
            @Override public synchronized void start() {
                if (cancelled || closed) throw new IllegalStateException("microphone cancelled");
                recorder.startRecording();
                if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                    throw new IllegalStateException("microphone busy");
            }
            @Override public int read(short[] target, int offset, int count) {
                return recorder.read(target, offset, count);
            }
            @Override public synchronized void cancel() {
                cancelled = true;
                if (!closed && recorder.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                    try { recorder.stop(); }
                    catch (IllegalStateException e) { Log.w("Termant", "screen mic stop failed", e); }
                }
            }
            @Override public synchronized void close() {
                if (closed) return;
                cancel(); closed = true;
                try { recorder.release(); }
                catch (Exception e) { Log.w("Termant", "screen mic release failed", e); }
            }
        };
    }
}
