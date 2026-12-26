package com.termant.app;

public final class IncrementalSpeechTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        check(IncrementalSpeech.whatsapp("व्हाट्सएप"));
        check(IncrementalSpeech.whatsapp("WhatsApp pe Tiku ko message"));
        check(!IncrementalSpeech.whatsapp("व्हाट्सएप मत खोलो"));
        check(!IncrementalSpeech.whatsapp("नहीं whatsapp"));
        check("टिकू".equals(IncrementalSpeech.person("व्हाट्सएप पे टिकू को मैसेज")));
        check("tiku".equals(IncrementalSpeech.person("WhatsApp pe Tiku ko")));
        check("tiku".equals(IncrementalSpeech.person("WhatsApp pe tiku")));
        check(IncrementalSpeech.person("WhatsApp pe").isEmpty());
        check(IncrementalSpeech.person("WhatsApp kholo").isEmpty());
        check(IncrementalSpeech.person("WhatsApp pe tiku ko msg मत भेजो").isEmpty());
        System.out.println("Incremental speech preview grammar checks passed");
    }
}
