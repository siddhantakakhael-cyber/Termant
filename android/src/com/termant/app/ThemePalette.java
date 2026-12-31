package com.termant.app;

/** Immutable-by-convention palette definitions, independent of Android UI classes. */
final class ThemePalette {
    private ThemePalette() { }
    // Order follows Theme's IDX_* constants.
    static final int[] DARK = {
            0xff0b141a, 0xff1f2c34, 0xff26353d, 0xffe9edef,
            0xff8696a0, 0xff00a884, 0xff001d17, 0xffff7474,
            0xffd8e6e1, 0xff8bd4bf, 0x29ffffff, 0xff222e35,
            0x3300a884, 0xff62d9bf,
    };
    static final int[] LIGHT = {
            0xffefeae2, 0xffffffff, 0xfff2f5f2, 0xff111b21,
            0xff667781, 0xff008069, 0xffffffff, 0xffb52f36,
            0xff314b42, 0xff176c53, 0x24000000, 0xffd1d7db,
            0x26008069, 0xff00a884,
    };
    static final int[] OLED = {
            0xff000000, 0xff111b21, 0xff1b292f, 0xffe9edef,
            0xff8696a0, 0xff00a884, 0xff001d17, 0xffff7474,
            0xffd8e6e1, 0xff8bd4bf, 0x29ffffff, 0xff222e35,
            0x3300a884, 0xff62d9bf,
    };
    static int[] choose(String mode, boolean systemDark) {
        if ("oled".equals(mode)) return OLED;
        if ("light".equals(mode) || ("auto".equals(mode) && !systemDark)) return LIGHT;
        return DARK;
    }
}
