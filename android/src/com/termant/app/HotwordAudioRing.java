package com.termant.app;

import java.util.Arrays;

/** Bounded 16 kHz PCM history for a future single-recorder wake handoff. */
final class HotwordAudioRing {
    static final int SAMPLE_RATE = 16000;
    static final int PRE_ROLL_SAMPLES = SAMPLE_RATE * 400 / 1000;
    private final short[] audio = new short[PRE_ROLL_SAMPLES];
    private int next, size;

    void add(short[] source, int offset, int count) {
        if (source == null || offset < 0 || count < 0 || offset > source.length - count)
            throw new IllegalArgumentException("invalid audio range");
        // Retain only the newest 400ms even when a read is larger than the ring.
        if (count > audio.length) { offset += count - audio.length; count = audio.length; }
        int first = Math.min(count, audio.length - next);
        System.arraycopy(source, offset, audio, next, first);
        System.arraycopy(source, offset + first, audio, 0, count - first);
        next = (next + count) % audio.length;
        size = Math.min(audio.length, size + count);
    }

    /** Returns a chronological, independent copy, never the writable backing array. */
    short[] snapshot() {
        short[] result = new short[size];
        int start = (next - size + audio.length) % audio.length;
        int first = Math.min(size, audio.length - start);
        System.arraycopy(audio, start, result, 0, first);
        System.arraycopy(audio, 0, result, first, size - first);
        return result;
    }

    /** Drop retained voice data whenever a session ends or loses the microphone. */
    void clear() { Arrays.fill(audio, (short) 0); next = 0; size = 0; }
}
