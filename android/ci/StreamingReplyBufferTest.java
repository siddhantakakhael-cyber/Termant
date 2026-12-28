package com.termant.app;

import java.util.List;

public final class StreamingReplyBufferTest {
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
    private static String join(List<String> xs) { return String.join(" ", xs); }
    public static void main(String[] args) {
        StreamingReplyBuffer b = new StreamingReplyBuffer();
        check(join(b.update("नमस्ते दोस्त। ", false)).equals("नमस्ते दोस्त।"), "first snapshot should emit complete sentence");
        check(join(b.update("नमस्ते दोस्त। आगे की बात पूरी हुई।", true)).equals("आगे की बात पूरी हुई।"), "final suffix");
        check(b.update("different", false).isEmpty() && b.changed(), "changed spoken prefix must cancel");
        StreamingReplyBuffer early = new StreamingReplyBuffer();
        check(join(early.update("Hello there friend ", false)).equals("Hello there friend"), "early first chunk");
        check(early.update("Hello there friend par", false).isEmpty(), "partial last word");
        check(join(early.update("Hello there friend partial tail", true)).equals("partial tail"), "final partial word");
        StreamingReplyBuffer revised = new StreamingReplyBuffer();
        check(revised.update("Hello wor", false).isEmpty(), "short unfinished first snapshot");
        check(join(revised.update("Hello world, welcome to Termant now. ", false)).startsWith("Hello world,"), "complete words emit");
        check(revised.update("Changed world, welcome to Termant now. ", false).isEmpty() && revised.changed(), "spoken correction cancels");
        StreamingReplyBuffer comma = new StreamingReplyBuffer();
        check(join(comma.update("This is long enough, nextword ", false)).equals("This is long enough,"), "comma pause");
        StreamingReplyBuffer shortAnswer = new StreamingReplyBuffer();
        check(join(shortAnswer.update("Yes", true)).equals("Yes"), "short final");
        StreamingReplyBuffer longWord = new StreamingReplyBuffer();
        String word = new String(new char[280]).replace('\0', 'x');
        check(String.join("", longWord.update(word, true)).equals(word), "long unbroken text");
        StreamingReplyBuffer streamedWord = new StreamingReplyBuffer();
        String partialWord = "https://example.com/" + new String(new char[180]).replace('\0', 'x');
        check(streamedWord.update(partialWord, false).isEmpty(), "long word first snapshot speculative");
        List<String> partial = streamedWord.update(partialWord + "y", false);
        check(!partial.isEmpty() && partial.get(0).length() <= 120, "long token stalled before completion");
        String suffix = String.join("", streamedWord.update(partialWord + "y", true));
        check((String.join("", partial) + suffix).equals(partialWord + "y"), "long token lost text");
        StreamingReplyBuffer unicode = new StreamingReplyBuffer();
        String emojiWord = new String(new char[119]).replace('\0', 'a') + "😀" + new String(new char[10]).replace('\0','b');
        unicode.update(emojiWord, false);
        List<String> first = unicode.update(emojiWord + "c", false);
        check(!first.isEmpty() && !Character.isHighSurrogate(first.get(0).charAt(first.get(0).length()-1)), "split surrogate");
        StreamingReplyBuffer longReply = new StreamingReplyBuffer();
        String longText = new String(new char[5000]).replace('\0', 'z');
        check(String.join("", longReply.update(longText, true)).equals(longText), "do not truncate long reply");
        System.out.println("streaming-reply-buffer=PASS");
    }
}
