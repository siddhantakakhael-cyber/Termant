package com.termant.app;

public final class PersonaTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        for (String id : new String[]{"jarvis", "friday", "sonic", "lora", "ultron", "mark2",
                "gf", "employee", "secretary", "manager", "miss_minute"}) check(id.equals(Persona.valid(id)));
        check("".equals(Persona.valid(""))); check("".equals(Persona.valid("invalid")));
        check("".equals(Persona.valid(null)));
        String customId = "custom_0123456789abcdef0123456789abcdef";
        check(customId.equals(Persona.valid(customId)));
        check("".equals(Persona.valid("custom_../unsafe")));
        check("".equals(Persona.valid("custom_0123456789abcdef0123456789abcdeF")));
        String original = "Open WhatsApp\n[file: /tmp/test image.png]";
        String first = Persona.request("Persona: Jarvis.", original);
        check(first.contains("Persona: Jarvis.")); check(first.endsWith(original));
        String second = Persona.request("Persona: Friday.", original);
        check(second.contains("Persona: Friday.")); check(!second.contains("Persona: Jarvis."));
        String off = Persona.request("", original);
        check(off.contains("No persona is selected")); check(off.endsWith(original));
        check("built-in".equals(Persona.withCustomStyle("built-in", "  ")));
        String custom = Persona.withCustomStyle("built-in", "  Be brief  ");
        check(custom.contains("built-in") && custom.contains("Be brief") && custom.contains("never override safety"));
        check(!Persona.withCustomStyle("other", "").contains("Be brief"));
        check(Persona.withCustomStyle("", "x".repeat(501)).endsWith("x".repeat(500)));
        System.out.println("Persona choice and per-turn instruction checks passed");
    }
}
