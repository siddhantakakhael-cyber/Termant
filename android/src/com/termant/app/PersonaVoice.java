package com.termant.app;

import java.util.Locale;

/** Best-effort characteristics for the phone TTS fallback, not a voice identity guarantee. */
final class PersonaVoice {
    private PersonaVoice() { }
    static boolean feminine(String persona) {
        return "gf".equals(persona) || "friday".equals(persona)
                || "lora".equals(persona) || "secretary".equals(persona) || "miss_minute".equals(persona);
    }
    static float pitch(String persona) {
        if (feminine(persona)) return 1.15f;
        if ("ultron".equals(persona)) return 0.76f;
        return 0.90f;
    }
    static float speed(String persona) { return "ultron".equals(persona) ? 0.88f : 1.0f; }
    static int labelledGenderScore(String name, String persona) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        boolean female = n.contains("female") || n.contains("feminine") || n.contains("woman");
        boolean male = !female && (n.contains("male") || n.contains("masculine") || n.contains("man"));
        if (!female && !male) return 0;
        return feminine(persona) == female ? 10 : -10;
    }
}
