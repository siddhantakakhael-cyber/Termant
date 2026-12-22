package com.termant.app;

public final class HandsFreeUtteranceTest {
    private static void check(String text, HandsFreeUtterance.Kind want) {
        HandsFreeUtterance.Kind got = HandsFreeUtterance.classify(text);
        if (got != want) throw new AssertionError(text + " got " + got + ", expected " + want);
    }
    public static void main(String[] args) {
        check(null, HandsFreeUtterance.Kind.IGNORE);
        check("  ... ", HandsFreeUtterance.Kind.IGNORE);
        check("HMM!", HandsFreeUtterance.Kind.IGNORE);
        check("um", HandsFreeUtterance.Kind.IGNORE);
        check("stop listening", HandsFreeUtterance.Kind.STOP);
        check("don't stop listening", HandsFreeUtterance.Kind.SEND);
        check("font bada karo", HandsFreeUtterance.Kind.REPLY_BIGGER);
        check("reply font smaller", HandsFreeUtterance.Kind.REPLY_SMALLER);
        check("show reply", HandsFreeUtterance.Kind.SHOW_REPLY);
        check("ye dikhao", HandsFreeUtterance.Kind.SEND);
        check("do not make reply text bigger", HandsFreeUtterance.Kind.SEND);
        check("hi", HandsFreeUtterance.Kind.SEND);
        check("weather today", HandsFreeUtterance.Kind.SEND);
        char[] large = new char[2001]; java.util.Arrays.fill(large, 'x');
        check(new String(large), HandsFreeUtterance.Kind.IGNORE);
        System.out.println("HandsFreeUtteranceTest PASS");
    }
}
