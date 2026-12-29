package com.termant.app;

import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Build the English model's keyword list without allowing ambiguous persona routing. */
final class HotwordPhrases {
    final String keywords;
    private final Map<String, String> targets;

    private HotwordPhrases(String keywords, Map<String, String> targets) {
        this.keywords = keywords;
        this.targets = Collections.unmodifiableMap(targets);
    }
    static HotwordPhrases compile(HotwordTokenizer tokenizer, Map<String, String> phrases) throws IOException {
        if (tokenizer == null || phrases == null || phrases.isEmpty() || phrases.size() > 32)
            throw new IOException("choose 1–32 wake phrases");
        Map<String, String> routes = new LinkedHashMap<>();
        java.util.Set<String> tokenLines = new java.util.HashSet<>();
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> entry : phrases.entrySet()) {
            String persona = entry.getKey();
            if (persona == null || (!persona.equals("termant") && Persona.valid(persona).isEmpty()))
                throw new IOException("invalid persona");
            String phrase = normalize(entry.getValue());
            String tokens = String.join(" ", tokenizer.encode(phrase));
            if (routes.put(phrase, persona) != null || !tokenLines.add(tokens))
                throw new IOException("wake phrases must be distinct");
            out.append(tokens).append('\n');
        }
        return new HotwordPhrases(out.toString(), routes);
    }
    String personaFor(String keyword) { return targets.get(normalize(keyword)); }
    private static String normalize(String phrase) {
        return phrase == null ? "" : phrase.trim().replaceAll(" +", " ").toUpperCase(Locale.ROOT);
    }
}
