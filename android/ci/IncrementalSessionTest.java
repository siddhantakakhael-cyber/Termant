package com.termant.app;

public final class IncrementalSessionTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        IncrementalSession s = new IncrementalSession();
        s.partial("व्हाट्सएप"); check(s.claimApp()); check(!s.claimApp());
        check(s.allowApp()); s.appResult(true);
        s.partial("व्हाट्सएप पे टिकू"); check("टिकू".equals(s.claimPerson()));
        check(s.allowPerson("टिकू")); check(s.claimPerson().isEmpty());
        s.partial("व्हाट्सएप पे रीना को"); check(!s.allowPerson("टिकू"));
        IncrementalSession f = new IncrementalSession();
        f.partial("WhatsApp pe Tiku"); check(f.claimApp()); f.appResult(true);
        f.finish("WhatsApp pe Tiku ko message karo");
        check("tiku".equals(f.claimPerson())); check(f.allowPerson("tiku"));
        f.cancel(); check(!f.allowPerson("tiku"));
        IncrementalSession n = new IncrementalSession();
        n.partial("whatsapp"); check(n.claimApp());
        n.partial("whatsapp mat kholo"); check(!n.allowApp());
        IncrementalSession bad = new IncrementalSession();
        bad.partial("whatsapp pe tiku"); check(bad.claimApp()); bad.appResult(true);
        bad.finish("whatsapp pe reena ko message karo"); check(bad.claimPerson().isEmpty());
        System.out.println("Incremental preview cancellation and ordering checks passed");
    }
}
