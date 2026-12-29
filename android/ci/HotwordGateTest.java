package com.termant.app;
public final class HotwordGateTest {
    public static void main(String[] args) {
        HotwordGate gate = new HotwordGate(0.02);
        if (gate.speech(new short[320], 0, 320)) throw new AssertionError("silence");
        short[] audio = new short[320]; java.util.Arrays.fill(audio, (short) 2000);
        if (!gate.speech(audio, 0, audio.length)) throw new AssertionError("audible frame");
        if (!gate.accept(100) || gate.accept(899) || !gate.accept(900) || gate.accept(100)) throw new AssertionError("cooldown");
        System.out.println("hotword-gate=PASS");
    }
}
