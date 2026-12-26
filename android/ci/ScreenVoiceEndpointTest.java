package com.termant.app;

import java.util.Arrays;

/** Synthetic PCM only; does not test a recognizer, microphone, or Android. */
public final class ScreenVoiceEndpointTest {
    private static void check(boolean condition, String why) {
        if (!condition) throw new AssertionError(why);
    }
    private static short[] frame(int value) {
        short[] out = new short[ScreenVoiceEndpoint.FRAME_SAMPLES];
        Arrays.fill(out, (short) value);
        return out;
    }
    private static short[] feed(ScreenVoiceEndpoint e, short[] frame, int count) {
        short[] result = null;
        for (int i = 0; i < count; i++) {
            short[] next = e.accept(frame);
            if (next != null) {
                check(result == null, "unexpected second result");
                result = next;
            }
        }
        return result;
    }
    public static void main(String[] args) {
        short[] quiet = frame(0), voice = frame(1000);
        ScreenVoiceEndpoint e = new ScreenVoiceEndpoint();
        check(feed(e, quiet, 40) == null, "silence emitted speech");
        check(feed(e, voice, 2) == null && feed(e, quiet, 20) == null, "transient emitted speech");
        check(feed(e, voice, 3) == null, "early onset emitted speech");
        check(feed(e, quiet, 18) == null, "less than 380 ms ended speech");
        short[] result = e.accept(quiet);
        check(result != null, "380 ms silence did not end speech");
        check(result.length == (10 + 19) * ScreenVoiceEndpoint.FRAME_SAMPLES, "pre-roll or silence length");
        check(result[7 * ScreenVoiceEndpoint.FRAME_SAMPLES] == 1000, "onset not retained");
        Arrays.fill(voice, (short) 0);
        check(result[7 * ScreenVoiceEndpoint.FRAME_SAMPLES] == 1000, "result aliases caller buffer");
        check(feed(e, quiet, 40) == null, "duplicate after endpoint");

        voice = frame(-32768);
        check(feed(e, voice, 3) == null, "negative PCM onset");
        check(feed(e, quiet, 18) == null, "premature silence");
        check(e.accept(voice) == null && feed(e, quiet, 18) == null, "voiced frame must reset silence");
        check(e.accept(quiet) != null, "reset silence never ended");

        check(feed(e, voice, 3) == null, "start cancellation test");
        e.reset();
        check(feed(e, quiet, 30) == null, "cancelled utterance was emitted");
        check(feed(e, voice, 650) == null, "long speech produced a partial command");
        check(feed(e, quiet, 18) == null && e.accept(voice) == null, "discard needs uninterrupted quiet");
        check(feed(e, quiet, 19) == null, "discard emitted a command");
        check(feed(e, voice, 3) == null && feed(e, quiet, 19) != null, "did not rearm after discard");
        try { e.accept(new short[10]); throw new AssertionError("short frame accepted"); }
        catch (IllegalArgumentException expected) { }
        System.out.println("PASS screen voice RMS endpoint (synthetic PCM only)");
    }
}
