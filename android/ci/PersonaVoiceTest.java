package com.termant.app;

public final class PersonaVoiceTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        check(PersonaVoice.feminine("gf"));
        check(PersonaVoice.feminine("friday"));
        check(!PersonaVoice.feminine("ultron"));
        check(PersonaVoice.pitch("friday") > PersonaVoice.pitch("ultron"));
        check(PersonaVoice.speed("ultron") < 1f);
        check(PersonaVoice.labelledGenderScore("female Hindi", "friday") > 0);
        check(PersonaVoice.labelledGenderScore("female Hindi", "ultron") < 0);
        check(PersonaVoice.labelledGenderScore("male Hindi", "ultron") > 0);
        check(PersonaVoice.labelledGenderScore("hi-in-x-hia", "ultron") == 0);
        System.out.println("Phone persona voice selection checks passed");
    }
}
