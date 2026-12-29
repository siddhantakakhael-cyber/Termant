package com.termant.app;

import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Compared against official SentencePiece output for the actual downloaded model. */
public final class HotwordTokenizerTest {
    public static void main(String[] args) throws Exception {
        Set<String> tokens = new HashSet<>();
        for (String line : Files.readAllLines(Paths.get(args[1]), StandardCharsets.UTF_8)) {
            int at = line.lastIndexOf(' ');
            if (at > 0) tokens.add(line.substring(0, at));
        }
        HotwordTokenizer tokenizer;
        try (FileInputStream in = new FileInputStream(args[0])) { tokenizer = new HotwordTokenizer(in, tokens); }
        List<String> vectors = Files.readAllLines(Paths.get(args[2]), StandardCharsets.UTF_8);
        for (String line : vectors) {
            String[] pair = line.split("\t", 2);
            String actual = String.join(" ", tokenizer.encode(pair[0]));
            if (!actual.equals(pair[1])) throw new AssertionError(pair[0] + ": " + actual + " != " + pair[1]);
        }
        for (String invalid : new String[]{"", "हेलो", "HELLO @ WORLD", "A"}) {
            try { tokenizer.encode(invalid); throw new AssertionError("accepted unsupported input: " + invalid); }
            catch (java.io.IOException expected) { }
        }
        java.util.Map<String, String> phrases = new java.util.LinkedHashMap<>();
        phrases.put("termant", "Hey Termant"); phrases.put("jarvis", "Hey Jarvis");
        phrases.put("friday", "Hey Friday"); phrases.put("ultron", "Hey Ultron"); phrases.put("miss_minute", "Hey Miss Minute");
        HotwordPhrases compiled = HotwordPhrases.compile(tokenizer, phrases);
        if (!"jarvis".equals(compiled.personaFor("HEY JARVIS")) || !"termant".equals(compiled.personaFor("hey termant"))
                || compiled.personaFor("HELLO JARVIS") != null || !compiled.keywords.contains("▁HE Y ▁JA R VI S"))
            throw new AssertionError("phrase routing or model tokens");
        phrases.put("friday", "hey jarvis");
        try { HotwordPhrases.compile(tokenizer, phrases); throw new AssertionError("duplicate wake phrase"); }
        catch (java.io.IOException expected) { }
        phrases.put("friday", "हेलो");
        try { HotwordPhrases.compile(tokenizer, phrases); throw new AssertionError("unsupported phrase"); }
        catch (java.io.IOException expected) { }
        System.out.println("persona keyword compilation=PASS");
        System.out.println("tokenizer matches official SentencePiece: " + vectors.size() + " phrases");
    }
}
