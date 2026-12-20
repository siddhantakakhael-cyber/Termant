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
        command("स्क्रॉल नीचे", OfflineScreenCommand.Kind.SCROLL, "down");
        command("scroll up", OfflineScreenCommand.Kind.SCROLL, "up");
        command("type do not leave.", OfflineScreenCommand.Kind.TYPE, "do not leave.");
        command("open WhatsApp", OfflineScreenCommand.Kind.OPEN_APP, "WhatsApp");
        command("go back", OfflineScreenCommand.Kind.BACK, "");
        command("stop listening", OfflineScreenCommand.Kind.STOP, "");
        rejects("do not click Settings");
        rejects("click send");
        rejects("click delete");
        rejects("scroll down then click send");
        rejects("please do something");
        rejects("click");
        System.out.println("Offline screen command parsing checks passed");
    }
}
