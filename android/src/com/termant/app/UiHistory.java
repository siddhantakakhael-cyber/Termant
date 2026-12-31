package com.termant.app;

import java.util.ArrayList;
import java.util.List;

/** A bounded undo stack of validated serialized configurations, oldest first. */
final class UiHistory {
    static final int LIMIT = 5;
    private UiHistory() { }

    static List<String> push(List<String> history, String current) {
        ArrayList<String> next = new ArrayList<>(history);
        next.add(current);
        while (next.size() > LIMIT) next.remove(0);
        return next;
    }
}
