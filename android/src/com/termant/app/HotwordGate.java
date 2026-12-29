package com.termant.app;

/** Small-frame RMS activity gate and monotonic duplicate-detection cooldown. */
final class HotwordGate {
    static final long COOLDOWN_MS = 800;
    private final double threshold;
    private long lastTrigger = Long.MIN_VALUE;
    HotwordGate(double threshold) {
        if (!Double.isFinite(threshold) || threshold <= 0 || threshold >= 1) throw new IllegalArgumentException("RMS threshold");
        this.threshold = threshold;
    }
    boolean speech(short[] samples, int offset, int count) {
        if (samples == null || offset < 0 || count <= 0 || offset > samples.length - count) throw new IllegalArgumentException("audio frame");
        double sum = 0;
        for (int i = offset; i < offset + count; i++) { double x = samples[i] / 32768.0; sum += x * x; }
        return Math.sqrt(sum / count) >= threshold;
    }
    boolean accept(long elapsedMs) {
        if (elapsedMs < 0 || (lastTrigger != Long.MIN_VALUE && (elapsedMs < lastTrigger || elapsedMs - lastTrigger < COOLDOWN_MS))) return false;
        lastTrigger = elapsedMs;
        return true;
    }
}
