package com.termant.app;

/** Pure host tests: parsing alone never accesses or acts on a screen. */
public final class OfflineScreenCommandTest {
    private static void command(String text, OfflineScreenCommand.Kind kind, String arg) {
        OfflineScreenCommand c = OfflineScreenCommand.parse(text);
        if (c == null || c.kind != kind || !c.argument.equals(arg)) throw new AssertionError(text);
    }
    private static void rejects(String text) {
        if (OfflineScreenCommand.parse(text) != null) throw new AssertionError(text);
    }
    public static void main(String[] args) {
        command("click Settings", OfflineScreenCommand.Kind.TAP, "Settings");
        command("tap on Search", OfflineScreenCommand.Kind.TAP, "Search");
        command("स्क्रॉल नीचे", OfflineScreenCommand.Kind.SCROLL, "up");
        command("नीचे स्क्रॉल करो", OfflineScreenCommand.Kind.SCROLL, "up");
        command("swipe down", OfflineScreenCommand.Kind.SCROLL, "down");
        command("व्हाट्सऐप खोलो", OfflineScreenCommand.Kind.OPEN_APP, "com.whatsapp");
        command("सेटिंग पर क्लिक करो", OfflineScreenCommand.Kind.TAP, "सेटिंग");
        command("scroll up", OfflineScreenCommand.Kind.SCROLL, "down");
        command("type do not leave.", OfflineScreenCommand.Kind.TYPE, "do not leave.");
        command("open WhatsApp", OfflineScreenCommand.Kind.OPEN_APP, "com.whatsapp");
        command("open What's App", OfflineScreenCommand.Kind.OPEN_APP, "com.whatsapp");
        command("go back", OfflineScreenCommand.Kind.BACK, "");
        command("stop listening", OfflineScreenCommand.Kind.STOP, "");
        command("WhatsApp kholo", OfflineScreenCommand.Kind.OPEN_APP, "com.whatsapp");
        command("WhatsApp khol", OfflineScreenCommand.Kind.OPEN_APP, "com.whatsapp");
        command("WhatsApp chalu karo", OfflineScreenCommand.Kind.OPEN_APP, "com.whatsapp");
        command("kholo Settings", OfflineScreenCommand.Kind.OPEN_APP, "Settings");
        command("chalu karo Settings", OfflineScreenCommand.Kind.OPEN_APP, "Settings");
        command("Settings dabao", OfflineScreenCommand.Kind.TAP, "Settings");
        command("Settings par click karo", OfflineScreenCommand.Kind.TAP, "Settings");
        command("tap karo Settings", OfflineScreenCommand.Kind.TAP, "Settings");
        command("dabao Settings", OfflineScreenCommand.Kind.TAP, "Settings");
        command("wapas", OfflineScreenCommand.Kind.BACK, "");
        command("peeche", OfflineScreenCommand.Kind.BACK, "");
        command("piche", OfflineScreenCommand.Kind.BACK, "");
        command("ruko", OfflineScreenCommand.Kind.STOP, "");
        command("band karo", OfflineScreenCommand.Kind.STOP, "");
        command("upar", OfflineScreenCommand.Kind.SCROLL, "down");
        command("neeche scroll karo", OfflineScreenCommand.Kind.SCROLL, "up");
        command("scroll niche", OfflineScreenCommand.Kind.SCROLL, "up");
        rejects("send dabao");
        rejects("delete par click karo");
        rejects("bhejo dabao");
        rejects("Settings kholo phir send dabao");
        rejects("Settings mat kholo");
        rejects("do not click Settings");
        rejects("click send");
        rejects("click delete");
        rejects("scroll down then click send");
        rejects("open WhatsApp and write hello");
        rejects("click Settings then scroll down");
        rejects("please do something");
        rejects("click");
        System.out.println("Offline screen command parsing checks passed");
    }
}
