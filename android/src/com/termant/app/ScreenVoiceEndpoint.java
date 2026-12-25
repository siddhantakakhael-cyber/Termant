package com.termant.app;

import java.util.Arrays;

/**
 * Bounded, frame-based RMS endpointing for a single screen-voice microphone.
 * A completed segment is returned once; this class never recognizes or executes it.
 * The caller must deliver 20 ms, 16 kHz, signed PCM frames in order, and must
 * invalidate recognition results when the user's session is stopped or paused.
 */
final class ScreenVoiceEndpoint {
    static final int SAMPLE_RATE = 16000;
    static final int FRAME_SAMPLES = 320; // 20 ms
    private static final int PRE_ROLL_FRAMES = 10; // 200 ms, including onset
    private static final int ONSET_FRAMES = 3; // reject a single transient
    private static final int SILENCE_FRAMES = 19; // 380 ms
    private static final int MAX_FRAMES = 600; // bound memory and latency to 12 s
    private static final double RMS_THRESHOLD = 550.0; // PCM16; requires phone validation

    private final short[] history = new short[PRE_ROLL_FRAMES * FRAME_SAMPLES];
    private final short[] segment = new short[MAX_FRAMES * FRAME_SAMPLES];
    private int historyNext, historyFrames, onset, silence, usedFrames;
    private boolean active, discarding;

    /** Accept exactly one 20 ms frame. Returns a fresh completed segment, or null. */
    short[] accept(short[] frame) {
        if (frame == null || frame.length != FRAME_SAMPLES)
            throw new IllegalArgumentException("expected one 20 ms PCM frame");
        boolean voiced = voiced(frame);
        if (discarding) {
            silence = voiced ? 0 : silence + 1;
            if (silence >= SILENCE_FRAMES) reset();
            return null;
        }
        if (!active) {
            remember(frame);
            onset = voiced ? onset + 1 : 0;
            if (onset < ONSET_FRAMES) return null;
            active = true;
            int first = (historyNext - historyFrames + PRE_ROLL_FRAMES) % PRE_ROLL_FRAMES;
            for (int i = 0; i < historyFrames; i++) {
                int index = (first + i) % PRE_ROLL_FRAMES;
                System.arraycopy(history, index * FRAME_SAMPLES, segment, usedFrames++ * FRAME_SAMPLES, FRAME_SAMPLES);
            }
            silence = 0;
            return null;
        }
        System.arraycopy(frame, 0, segment, usedFrames++ * FRAME_SAMPLES, FRAME_SAMPLES);
        silence = voiced ? 0 : silence + 1;
        if (silence >= SILENCE_FRAMES) {
            short[] result = Arrays.copyOf(segment, usedFrames * FRAME_SAMPLES);
            reset();
            return result;
        }
        if (usedFrames >= MAX_FRAMES) {
            // Never split a long utterance into executable fragments. Ignore it
            // until a full quiet interval establishes a new utterance boundary.
            reset();
            discarding = true;
        }
        return null;
    }

    /** True from the first voiced onset candidate until endpoint or discard. */
    boolean hasSpeechCandidate() { return !discarding && (active || onset > 0); }

    /** Drop an unfinished utterance when a session is cancelled or paused. */
    void reset() {
        historyNext = historyFrames = onset = silence = usedFrames = 0;
        active = false;
        discarding = false;
        Arrays.fill(history, (short) 0);
        Arrays.fill(segment, (short) 0);
    }

    private void remember(short[] frame) {
        System.arraycopy(frame, 0, history, historyNext * FRAME_SAMPLES, FRAME_SAMPLES);
        historyNext = (historyNext + 1) % PRE_ROLL_FRAMES;
        if (historyFrames < PRE_ROLL_FRAMES) historyFrames++;
    }

    private static boolean voiced(short[] frame) {
        double sum = 0;
        for (short sample : frame) sum += (double) sample * sample;
        return sum / frame.length >= RMS_THRESHOLD * RMS_THRESHOLD;
    }
}
