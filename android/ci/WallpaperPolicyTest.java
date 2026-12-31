package com.termant.app;

public final class WallpaperPolicyTest {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    public static void main(String[] args) {
        check(WallpaperPolicy.dim(-1) == 0 && WallpaperPolicy.dim(100) == 85 && WallpaperPolicy.dim(43) == 43, "dim clamp");
        check(WallpaperPolicy.sample(0, 1) == 0 && WallpaperPolicy.sample(100001, 1) == 0, "invalid bounds");
        check(WallpaperPolicy.sample(1600, 1600) == 1 && WallpaperPolicy.sample(6400, 1200) == 4, "bounded bitmap");
        check(WallpaperPolicy.sample(100000, 100000) == 64, "huge bitmap");
        System.out.println("wallpaper-policy=PASS");
    }
}
