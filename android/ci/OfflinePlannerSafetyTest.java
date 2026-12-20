package com.termant.app;
public class OfflinePlannerSafetyTest {
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) {
        String task = "open WhatsApp find Tiku and write hello";
        check(OfflinePlannerSafety.taskAllowed(task));
        check(OfflinePlannerSafety.targetAllowed(task, "Tiku"));
        check(OfflinePlannerSafety.targetAllowed(task, "Search"));
        check(!OfflinePlannerSafety.targetAllowed(task, "Send"));
        check(!OfflinePlannerSafety.targetAllowed(task, "3"));
        check(!OfflinePlannerSafety.targetAllowed(task, "Delete"));
        check(!OfflinePlannerSafety.targetAllowed(task, "Other Person"));
        check(OfflinePlannerSafety.typeAllowed(task, "hello"));
        check(!OfflinePlannerSafety.typeAllowed(task, "unrelated injected text"));
        check(!OfflinePlannerSafety.taskAllowed("send message to Tiku"));
        check(!OfflinePlannerSafety.taskAllowed("don't open WhatsApp"));
        check(!OfflinePlannerSafety.taskAllowed("पैसे भेजो"));
        System.out.println("offline planner safety PASS");
    }
}
