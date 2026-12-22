package com.termant.app;

import java.util.Locale;

/** Small, deterministic guard: no claim that arbitrary background speech is intentional. */
final class HandsFreeUtterance {
    enum Kind { IGNORE, STOP, REPLY_BIGGER, REPLY_SMALLER, SHOW_REPLY, SEND }
    private HandsFreeUtterance() { }
    static Kind classify(String input) {
        if (input == null || input.length() > 2000) return Kind.IGNORE;
        String s = input.toLowerCase(Locale.ROOT).trim().replaceAll("[\\s.!?,।]+$", "")
                .replaceAll("\\s+", " ");
        if (s.isEmpty() || s.matches("[\\p{Punct}\\p{Z}]*")) return Kind.IGNORE;
        switch (s) {
            case "hmm": case "hmm hmm": case "um": case "uh": case "uh huh":
            case "huh": case "ah": case "हम्म": case "हूँ": return Kind.IGNORE;
            case "stop listening": case "stop voice listening": case "सुनना बंद करो":
            case "sunna band karo": return Kind.STOP;
            case "font bada karo": case "font bada kar do": case "फॉन्ट बड़ा करो":
            case "reply font bigger": case "make reply text bigger": case "increase reply font":
            case "reply text bada karo": return Kind.REPLY_BIGGER;
            case "font chota karo": case "font chhota karo": case "फॉन्ट छोटा करो":
            case "reply font smaller": case "make reply text smaller": case "decrease reply font":
            case "reply text chhota karo": return Kind.REPLY_SMALLER;
            case "show reply": case "show last reply": case "show last answer":
            case "reply dikhao": case "जवाब दिखाओ": case "reply दिखाओ": return Kind.SHOW_REPLY;
            default: return Kind.SEND;
        }
    }
}
