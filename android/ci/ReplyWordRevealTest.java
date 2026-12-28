package com.termant.app;

public final class ReplyWordRevealTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        ReplyWordReveal r = new ReplyWordReveal();
        r.update("नमस्ते दो", false);
        check(r.hasNext(), "first complete word"); r.advance();
        check(r.visible().equals("नमस्ते"), "first word only");
        r.advance(); // only a trailing separator may be revealed
        check(!r.hasNext(), "incomplete word waits");
        r.update("नमस्ते दुनिया और 😀 दोस्त", false);
        r.advance();
        check(r.visible().trim().equals("नमस्ते दुनिया"), "extended Hindi word");
        r.update("नमस्ते दुनिया और 😀 दोस्त", true);
        while (r.hasNext()) r.advance();
        check(r.visible().equals("नमस्ते दुनिया और 😀 दोस्त"), "complete final word and emoji");
        r.update("नया जवाब", true);
        check(r.visible().isEmpty(), "revised prefix resets");
        r.advance(); check(r.visible().equals("नया"), "revised text starts again");
        r.update("", true); check(r.visible().isEmpty() && !r.hasNext(), "empty revision");
        r.update("single", false); check(!r.hasNext(), "partial single word");
        r.update("single", true); r.advance(); check(r.visible().equals("single"), "single final word");
        System.out.println("Reply word reveal: PASS");
    }
}
