package com.termant.app;

import android.content.Context;

/** Termant’s quiet, conversational dark palette. */
final class Theme {
    private Theme() {
    }

    // Deep space: the phone at night with a live line on it — a black with a
    // blue-violet undertone, and an accent that glows instead of shouts.
    static final int[] DARK = {
            0xff101211, 0xff1c201e, 0xff292e2b, 0xfff5f2e9,
            0xffa8aaa3, 0xffc7a75d, 0xff16130c, 0xffd86767,
            0xffe8ddc4, 0xff9ebfa7, 0x29ffffff, 0xff3a403c,
            0x33c7a75d, 0xffa98848,
    };
    static final int[] LIGHT = {
            0xfff5f2ec, 0xffffffff, 0xffeeefea, 0xff202825,
            0xff65716a, 0xff8a6b2d, 0xffffffff, 0xffb52f36,
            0xff49554c, 0xff35775d, 0x24000000, 0xffdcded8,
            0x268a6b2d, 0xffa78543,
    };
    // The one that is not quiet: a warm black that glows, for the user who wants
    // the phone to feel like it is on fire while it works.
    static final int[] EMBER = {
            0xff150d09, // BG
            0xff211510, // SURFACE
            0xff2e1d15, // SURFACE_HIGH
            0xfff6ede3, // TEXT
            0xffab927d, // MUTED
            0xffff5c33, // ACCENT
            0xff2b0d02, // ON_ACCENT
            0xffff8a76, // ERROR
            0xffead9c6, // KEY_TEXT
            0xff8fd6a4, // CODE
            0x33ffffff, // RIPPLE
            0xff402a1d, // OUTLINE
            0x2aff5c33, // ACCENT_SOFT
            0xffffb25c, // ACCENT2
    };

    // Ultron: deep purple black, glowing violet seam, lavender rings.
    static final int[] ULTRON = {
            0xff0a0614, // BG
            0xff170f2b, // SURFACE
            0xff241740, // SURFACE_HIGH
            0xfff1eafd, // TEXT
            0xff9d8fc4, // MUTED
            0xffa855f7, // ACCENT
            0xffffffff, // ON_ACCENT
            0xffff6b81, // ERROR
            0xffd9ccf5, // KEY_TEXT
            0xffc084fc, // CODE
            0x29ffffff, // RIPPLE
            0xff35245e, // OUTLINE
            0x26a855f7, // ACCENT_SOFT
            0xffe879f9, // ACCENT2
    };

    static final int IDX_BG = 0, IDX_SURFACE = 1, IDX_SURFACE_HIGH = 2,
            IDX_TEXT = 3, IDX_MUTED = 4, IDX_ACCENT = 5, IDX_ON_ACCENT = 6,
            IDX_ERROR = 7, IDX_KEY_TEXT = 8, IDX_CODE = 9, IDX_RIPPLE = 10, IDX_OUTLINE = 11,
            IDX_ACCENT_SOFT = 12, IDX_ACCENT2 = 13;

    private static int[] current = DARK;

    /** Saved preferences are retained; old colour names render as the dark palette. */
    static void apply(Context c) {
        String theme = currentName(c);
        boolean systemDark = (c.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        current = theme.equals("light") || (theme.equals("auto") && !systemDark) ? LIGHT : DARK;
    }

    static String currentName(Context c) {
        String name = c.getSharedPreferences("termant", Context.MODE_PRIVATE).getString("theme", "light");
        return "light".equals(name) || "dark".equals(name) || "auto".equals(name)
                || "ember".equals(name) || "ultron".equals(name) ? name : "light";
    }

    static void set(Context c, String name) {
        if (!"dark".equals(name) && !"light".equals(name) && !"auto".equals(name)) return;
        c.getSharedPreferences("termant", Context.MODE_PRIVATE)
                .edit().putString("theme", name).apply();
        apply(c);
    }

    static boolean isLight() {
        return current == LIGHT;
    }

    /** The terminal stays dark even when the surrounding app is light. */
    static int terminalBg() {
        return 0xff101211;
    }

    static int code() {
        return current[IDX_CODE];
    }

    static int ripple() {
        return current[IDX_RIPPLE];
    }

    /** Hairlines: the edge of a card, the line between two rows. */
    static int outline() {
        return current[IDX_OUTLINE];
    }

    /** The accent colour thinned out, as a background for something that is chosen or important. */
    static int accentSoft() {
        return current[IDX_ACCENT_SOFT];
    }

    static int bg() {
        return current[IDX_BG];
    }

    static int surface() {
        return current[IDX_SURFACE];
    }

    static int surfaceHigh() {
        return current[IDX_SURFACE_HIGH];
    }

    static int text() {
        return current[IDX_TEXT];
    }

    static int muted() {
        return current[IDX_MUTED];
    }

    static int accent() {
        return current[IDX_ACCENT];
    }

    static int onAccent() {
        return current[IDX_ON_ACCENT];
    }

    /** The accent's partner for a gradient: the glow the accent runs into. */
    static int accent2() {
        return current[IDX_ACCENT2];
    }

    static int error() {
        return current[IDX_ERROR];
    }

    static int keyText() {
        return current[IDX_KEY_TEXT];
    }
}
