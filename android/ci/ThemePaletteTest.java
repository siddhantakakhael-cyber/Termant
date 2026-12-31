package com.termant.app;

public final class ThemePaletteTest {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    public static void main(String[] args) {
        check(ThemePalette.DARK[0] == 0xff0b141a && ThemePalette.DARK[1] == 0xff1f2c34, "dark surfaces");
        check(ThemePalette.DARK[3] == 0xffe9edef && ThemePalette.DARK[4] == 0xff8696a0, "dark text");
        check(ThemePalette.DARK[5] == 0xff00a884 && ThemePalette.DARK[11] == 0xff222e35, "dark accent and divider");
        check(ThemePalette.LIGHT[0] == 0xffefeae2 && ThemePalette.LIGHT[1] == 0xffffffff && ThemePalette.LIGHT[5] == 0xff008069, "light palette");
        check(ThemePalette.OLED[0] == 0xff000000 && ThemePalette.OLED[1] == 0xff111b21, "OLED palette");
        check(ThemePalette.choose("oled", false) == ThemePalette.OLED, "OLED remains black in day mode");
        check(ThemePalette.choose("auto", false) == ThemePalette.LIGHT && ThemePalette.choose("auto", true) == ThemePalette.DARK, "system mode");
        check(ThemePalette.choose("dark", false) == ThemePalette.DARK && ThemePalette.choose("unknown", false) == ThemePalette.DARK, "safe default");
        System.out.println("theme-palette=PASS");
    }
}
