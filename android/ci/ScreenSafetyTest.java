package com.termant.app;

public final class ScreenSafetyTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        for (String hint : new String[]{"Password", "enter PASSCODE", "Enter PIN", "otp code", "पासवर्ड", "ओटीपी"})
            check(ScreenSafety.secretHint(hint));
        for (String hint : new String[]{null, "", "Pinterest", "shipping", "Search settings"})
            check(!ScreenSafety.secretHint(hint));
        check(ScreenSafety.sameSnapshot(123, 123));
        check(!ScreenSafety.sameSnapshot(0, 0));
        check(!ScreenSafety.sameSnapshot(1, 2));
        java.util.List<String> names = java.util.Arrays.asList("Alice", "Alice Smith", "Bob", "BOB");
        check(ScreenSafety.uniqueLabel(names, "Alice") == 0);
        check(ScreenSafety.uniqueLabel(names, "smith") == 1);
        check(ScreenSafety.uniqueLabel(names, "Bob") == -2);
        check(ScreenSafety.uniqueLabel(names, "Ali") == -2);
        check(ScreenSafety.uniqueLabel(names, "Missing") == -1);
        System.out.println("Screen agent safety checks passed");
    }
}
