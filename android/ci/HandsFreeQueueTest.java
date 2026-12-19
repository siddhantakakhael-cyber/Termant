package com.termant.app;

public final class HandsFreeQueueTest {
    private static void check(boolean condition) { if (!condition) throw new AssertionError(); }
    public static void main(String[] args) {
        HandsFreeQueue q = new HandsFreeQueue();
        check(!q.offer("  ")); check(q.offer(" first ")); check(q.offer("second"));
        check(q.take(true, false, true) == null);
        check(q.take(false, true, true) == null);
        check(q.take(false, false, false) == null);
        check(q.size() == 2);
        check("first".equals(q.take(false, false, true)));
        check("second".equals(q.take(false, false, true)));
        for (int i = 0; i < 32; i++) check(q.offer("task " + i));
        check(!q.offer("overflow")); q.clear(); check(q.size() == 0);
        check(q.take(false, false, true) == null);
        System.out.println("Hands-free command queue checks passed");
    }
}
