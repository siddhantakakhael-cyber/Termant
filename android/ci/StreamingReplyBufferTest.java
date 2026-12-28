package com.termant.app;

import java.util.List;

public final class StreamingReplyBufferTest {
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
    private static String join(List<String> xs) { return String.join(" ", xs); }
    public static void main(String[] args) {
        StreamingReplyBuffer b = new StreamingReplyBuffer();
        check(b.update("नमस्ते दोस्त।", false).isEmpty(), "no speculative first snapshot");
        List<String> first = b.update("नमस्ते दोस्त। आगे की बात", false);
        check(join(first).equals("नमस्ते दोस्त।"), "stable first sentence should speak before completion: " + first);
        check(join(b.update("नमस्ते दोस्त। आगे की बात पूरी हुई।", true)).equals("आगे की बात पूरी हुई।"), "final suffix");
        check(b.update("different", false).isEmpty() && b.changed(), "changed spoken prefix must cancel");
        StreamingReplyBuffer corrected = new StreamingReplyBuffer();
        corrected.update("Hello wor", false);
        check(corrected.update("Hello world, welcome to Termant now.", false).isEmpty(), "unstable text spoken");
        check(join(corrected.update("Hello world, welcome to Termant now. More", false)).equals("Hello world, welcome to Termant now."), "corrected stable prefix");
        StreamingReplyBuffer shortAnswer = new StreamingReplyBuffer();
        check(join(shortAnswer.update("Yes", true)).equals("Yes"), "short final");
        StreamingReplyBuffer longWord = new StreamingReplyBuffer();
        String word = new String(new char[280]).replace('\0', 'x');
        check(String.join("", longWord.update(word, true)).equals(word), "long unbroken text");
        StreamingReplyBuffer streamedWord = new StreamingReplyBuffer();
        String partialWord = "https://example.com/" + new String(new char[180]).replace('\0', 'x');
        check(streamedWord.update(partialWord, false).isEmpty(), "first snapshot remains speculative");
        List<String> partial = streamedWord.update(partialWord + "y", false);
        check(!partial.isEmpty() && partial.get(0).length() <= 120, "long token stalled before completion");
        String suffix = String.join("", streamedWord.update(partialWord + "y", true));
        check((String.join("", partial) + suffix).equals(partialWord + "y"), "long token lost text");
        StreamingReplyBuffer longReply = new StreamingReplyBuffer();
        String longText = new String(new char[5000]).replace('\0', 'z');
        check(String.join("", longReply.update(longText, true)).equals(longText), "do not truncate long reply");
        System.out.println("streaming-reply-buffer=PASS");
    }
}
