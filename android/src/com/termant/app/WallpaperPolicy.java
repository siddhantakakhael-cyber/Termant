package com.termant.app;

/** Bounds the selected wallpaper's opacity and decoded dimensions. */
final class WallpaperPolicy {
    private WallpaperPolicy() { }
    static int dim(int value) { return Math.max(0, Math.min(85, value)); }
    static int sample(int width, int height) {
        if (width < 1 || height < 1 || width > 100000 || height > 100000) return 0;
        int sample = 1;
        while (width / sample > 1600 || height / sample > 1600) sample *= 2;
        return sample;
    }
}
