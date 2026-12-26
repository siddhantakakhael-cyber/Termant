package com.termant.app;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Three palettes: dark (default), light and ember. Picked from Settings →
 * Theme, which goes dark, light, ember, dark... Screens read the colours
 * when they are built, so the activity rebuilds itself after a switch.
 */
final class Theme {
    private Theme() {
    }

    // Deep space: the phone at night with a live line on it — a black with a
    // blue-violet undertone, and an accent that glows instead of shouts.
    static final int[] DARK = {
            0xff05070d, // BG
            0xff0d1420, // SURFACE
            0xff16202f, // SURFACE_HIGH
            0xffe9f1fb, // TEXT
            0xff7f8ca6, // MUTED
            0xff2fd6ff, // ACCENT
            0xff03121c, // ON_ACCENT
            0xffff6b81, // ERROR
            0xffc6d3ec, // KEY_TEXT
            0xff79e6a4, // CODE
            0x29ffffff, // RIPPLE
            0xff1c2840, // OUTLINE
            0x262fd6ff, // ACCENT_SOFT
            0xff8b5cf6, // ACCENT2
    };
    static final int[] LIGHT = {
            0xfff3f6fb, // BG
            0xffffffff, // SURFACE
            0xffe8edf5, // SURFACE_HIGH
            0xff182030, // TEXT
            0xff5c6880, // MUTED
            0xff0891b2, // ACCENT
            0xffffffff, // ON_ACCENT
            0xffcb2431, // ERROR
            0xff4a5568, // KEY_TEXT
            0xff0e7a4f, // CODE
            0x24000000, // RIPPLE
            0xffd4dcea, // OUTLINE
            0x260891b2, // ACCENT_SOFT
            0xff7c3aed, // ACCENT2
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

    /** Reads the saved theme preference; call once early (e.g. in onCreate). */
    static void apply(Context c) {
        SharedPreferences p = c.getSharedPreferences("termant", Context.MODE_PRIVATE);
        String theme = p.getString("theme", "dark");
        current = theme.equals("light") ? LIGHT : theme.equals("ember") ? EMBER
                : theme.equals("ultron") ? ULTRON : DARK;
    }

    static String currentName(Context c) {
        return c.getSharedPreferences("termant", Context.MODE_PRIVATE)
                .getString("theme", "dark");
    }

    static void set(Context c, String name) {
        c.getSharedPreferences("termant", Context.MODE_PRIVATE)
                .edit().putString("theme", name).apply();
        apply(c);
    }

    static boolean isLight() {
        return current == LIGHT;
    }

    /** The terminal's background: the app's background, in both themes. */
    static int terminalBg() {
        return current[IDX_BG];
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
