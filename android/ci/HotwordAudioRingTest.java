package com.termant.app;

import java.util.Arrays;

public final class HotwordAudioRingTest {
    public static void main(String[] args) {
        HotwordAudioRing ring = new HotwordAudioRing();
        if (ring.snapshot().length != 0 || HotwordAudioRing.PRE_ROLL_SAMPLES != 6400) throw new AssertionError("initial state");
        short[] input = new short[10000];
        for (int i = 0; i < input.length; i++) input[i] = (short) i;
        ring.add(input, 0, 5000);
        ring.add(input, 5000, 3000);
        if (!Arrays.equals(ring.snapshot(), Arrays.copyOfRange(input, 1600, 8000))) throw new AssertionError("wrap/order");
        short[] copy = ring.snapshot(); copy[0] = -1;
        if (ring.snapshot()[0] == -1) throw new AssertionError("snapshot aliases ring");
        ring.add(input, 0, input.length);
        if (!Arrays.equals(ring.snapshot(), Arrays.copyOfRange(input, 3600, 10000))) throw new AssertionError("large frame");
        ring.clear();
        if (ring.snapshot().length != 0) throw new AssertionError("clear");
        ring.add(input, 0, 2);
        if (!Arrays.equals(ring.snapshot(), new short[]{0, 1})) throw new AssertionError("restart");
        try { ring.add(input, 9999, 2); throw new AssertionError("invalid range accepted"); }
        catch (IllegalArgumentException expected) { }
        System.out.println("hotword 400ms ring=PASS");
    }
}
