package com.termant.app;

import java.util.ArrayList;
import java.util.List;

public final class UiHistoryTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        List<String> original = new ArrayList<>();
        List<String> history = original;
        for (int i = 0; i < 8; i++) history = UiHistory.push(history, "config-" + i);
        check(original.isEmpty(), "push must not mutate input");
        check(history.size() == 5, "history is bounded");
        check("config-3".equals(history.get(0)), "oldest retained config");
        check("config-7".equals(history.get(4)), "newest retained config");
        System.out.println("ui-history=PASS");
    }
}
