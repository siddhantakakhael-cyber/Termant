package com.termant.app;

import java.util.List;

public final class ReplyVoiceTextTest {
    private static void check(boolean value, String why) { if (!value) throw new AssertionError(why); }
    public static void main(String[] args) {
        for (String text : new String[]{"", "Hello. How are you?", "नमस्ते, आपका message तैयार है।",
                "a".repeat(179) + "😀" + "z".repeat(200), "क".repeat(500), "a  b\nc"}) {
            List<String> parts = ReplyVoiceText.chunks(text, 180);
            StringBuilder joined = new StringBuilder();
            for (String part : parts) {
                check(part.length() <= 180 && !part.isEmpty(), "invalid chunk length");
                check(!Character.isHighSurrogate(part.charAt(part.length() - 1)), "split surrogate");
                check(!Character.isLowSurrogate(part.charAt(0)), "split surrogate");
                joined.append(part);
            }
            check(text.equals(joined.toString()), "lost content");
        }
        check("hi".equals(ReplyVoiceText.language("नमस्ते hello")), "Hindi selection");
        check("en".equals(ReplyVoiceText.language("Hello there")), "English selection");
        System.out.println("reply-voice-text=PASS (chunks and script routing, not pronunciation)");
    }
}
