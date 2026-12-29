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
        check(early.update("Hello there friend ", false).isEmpty(), "wait for sentence boundary");
        check(early.update("Hello there friend par", false).isEmpty(), "partial last word");
        check(join(early.update("Hello there friend partial tail", true)).equals("Hello there friend partial tail"), "final partial word");
        StreamingReplyBuffer revised = new StreamingReplyBuffer();
        check(revised.update("Hello wor", false).isEmpty(), "short unfinished first snapshot");
        check(join(revised.update("Hello world, welcome to Termant now. ", false)).equals("Hello world, welcome to Termant now."), "complete sentence emits");
        check(revised.update("Changed world, welcome to Termant now. ", false).isEmpty() && revised.changed(), "spoken correction cancels");
        StreamingReplyBuffer comma = new StreamingReplyBuffer();
        check(comma.update("This is long enough, nextword ", false).isEmpty(), "comma alone is not a sentence");
        check(join(comma.update("This is long enough, nextword finishes. ", false)).equals("This is long enough, nextword finishes."), "sentence emitted once");
        StreamingReplyBuffer ahead = new StreamingReplyBuffer();
        check(join(ahead.update("First sentence. Second sentence. ", false)).equals("First sentence. Second sentence."), "queue sentences in order");
        StreamingReplyBuffer shortAnswer = new StreamingReplyBuffer();
        check(join(shortAnswer.update("Yes", true)).equals("Yes"), "short final");
        StreamingReplyBuffer longWord = new StreamingReplyBuffer();
        String word = new String(new char[280]).replace('\0', 'x');
        check(String.join("", longWord.update(word, true)).equals(word), "long unbroken text");
        StreamingReplyBuffer streamedWord = new StreamingReplyBuffer();
        String partialWord = "https://example.com/" + new String(new char[180]).replace('\0', 'x');
        check(streamedWord.update(partialWord, false).isEmpty(), "long word first snapshot speculative");
        check(streamedWord.update(partialWord + "y", false).isEmpty(), "unfinished token must wait for a boundary");
        check(String.join("", streamedWord.update(partialWord + "y", true)).equals(partialWord + "y"), "long token lost text");
        StreamingReplyBuffer unicode = new StreamingReplyBuffer();
        String emojiWord = new String(new char[119]).replace('\0', 'a') + "😀" + new String(new char[10]).replace('\0','b');
        unicode.update(emojiWord, false);
        check(unicode.update(emojiWord + "c", false).isEmpty(), "unfinished emoji word spoken");
        List<String> first = unicode.update(emojiWord + "c ", false);
        check(!first.isEmpty() && !Character.isHighSurrogate(first.get(0).charAt(first.get(0).length()-1)), "split surrogate");
        StreamingReplyBuffer longReply = new StreamingReplyBuffer();
        String longText = new String(new char[5000]).replace('\0', 'z');
        check(String.join("", longReply.update(longText, true)).equals(longText), "do not truncate long reply");
        System.out.println("streaming-reply-buffer=PASS");
    }
}
