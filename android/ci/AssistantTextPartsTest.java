package com.termant.app;

public final class AssistantTextPartsTest {
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }
    public static void main(String[] args) {
        AssistantTextParts p = new AssistantTextParts();
        p.append("a:0", "रुको, "); p.append("a:0", "मैं देखती हूँ। ");
        String first = p.snapshot();
        p.append("b:0", "");
        check(p.snapshot().equals(first), "empty next part must not erase previous text");
        p.append("b:0", "मुझे परिणाम मिला।");
        check(p.snapshot().equals(first + "\n\nमुझे परिणाम मिला।"), "parts must remain in order");
        check(AssistantTextParts.combine(p.prefix(), "अंतिम जवाब")
                .equals(first + "\n\nअंतिम जवाब"), "final answer keeps earlier messages");
        System.out.println("assistant-text-parts=PASS");
    }
}
