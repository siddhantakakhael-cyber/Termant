package com.termant.app;

import java.util.Arrays;
import java.util.Collections;

/** Heuristic policy and consent checks; does not click a real phone. */
public final class ScreenActionPolicyTest {
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private static ScreenActionPolicy.Decision point(boolean confirmation, ScreenActionPolicy.PointTarget... hits) {
        return ScreenActionPolicy.pointDecision(Arrays.asList(hits), confirmation, null, false, false, false);
    }
    public static void main(String[] args) {
        for (String label : new String[]{"Send", "SEND MESSAGE", "Submit form", "Post", "Publish", "Confirm",
                "Pay now", "Buy", "Place order", "Transfer", "Checkout", "Delete account", "Remove", "Uninstall",
                "Erase", "Reset phone", "Change password", "Update email", "Disable two-factor", "Close account", "Allow access", "Grant permission", "Log out", "Sign out",
                "भेजें", "भेजिए", "हटाएँ", "मिटाएं", "भुगतान", "अनुमति", "Ｓｅｎｄ", "Se\u200bnd", "डिलीट"})
            check(ScreenActionPolicy.needsTapApproval(label), "final action missed: " + label);
        for (String label : new String[]{null, "", "Settings", "Camera", "Network & internet", "Search settings", "Sender profile",
                "Payment methods", "Order history", "Open chat", "Reply", "Call history", "Sign in", "Install", "Next", "Continue", "OK", "Save", "हाँ", "Chat about sending"})
            check(!ScreenActionPolicy.needsTapApproval(label), "ordinary control asked: " + label);
        check(ScreenActionPolicy.securityContext("Change password") && ScreenActionPolicy.saveControl("Save"), "security save context");
        check(ScreenActionPolicy.confirmationContext("Are you sure you want to delete this account?"), "confirmation not recognized");
        check(!ScreenActionPolicy.confirmationContext("Search messages and send a reply"), "ordinary screen mistaken for a confirmation");
        check(!ScreenActionPolicy.confirmationContext("Delete account"), "another button is not a confirmation warning");
        ScreenActionPolicy.PointTarget parent = new ScreenActionPolicy.PointTarget("root/0", "Settings");
        ScreenActionPolicy.PointTarget search = new ScreenActionPolicy.PointTarget("root/0/1", "Search");
        check(point(false, parent, search) == ScreenActionPolicy.Decision.ALLOW, "routine nested control");
        check(point(false, new ScreenActionPolicy.PointTarget("root/0", ""), search) == ScreenActionPolicy.Decision.ALLOW, "blank container");
        check(point(false, new ScreenActionPolicy.PointTarget("root/0/1", "Next")) == ScreenActionPolicy.Decision.ALLOW, "navigation");
        check(point(true, new ScreenActionPolicy.PointTarget("root/0/1", "Next")) == ScreenActionPolicy.Decision.APPROVE, "explicit confirmation");
        check(point(false, new ScreenActionPolicy.PointTarget("root/0/1", "Send")) == ScreenActionPolicy.Decision.APPROVE, "send");
        check(point(false, new ScreenActionPolicy.PointTarget("root/0/1", "Open Delete account", false, true, false)) == ScreenActionPolicy.Decision.APPROVE, "separate description");
        check(point(false, new ScreenActionPolicy.PointTarget("root/0/1", "Send this draft", true, false, false)) == ScreenActionPolicy.Decision.ALLOW, "draft text is not a commit");
        check(point(false, new ScreenActionPolicy.PointTarget("root/0", "Delete"),
                new ScreenActionPolicy.PointTarget("root/0/1", "draft", true, false, false)) == ScreenActionPolicy.Decision.REFUSE, "risky parent around input");
        check(point(false, new ScreenActionPolicy.PointTarget("root/0/1", "")) == ScreenActionPolicy.Decision.REFUSE, "unknown point");
        check(ScreenActionPolicy.pointDecision(Collections.<ScreenActionPolicy.PointTarget>emptyList(), false, null, false, false, false) == ScreenActionPolicy.Decision.REFUSE, "empty point");
        check(point(false, search, new ScreenActionPolicy.PointTarget("root/0/2", "Delete")) == ScreenActionPolicy.Decision.REFUSE, "overlapping controls");
        check(ScreenActionPolicy.pointDecision(Arrays.asList(new ScreenActionPolicy.PointTarget("root/0", "")), false, "Search", false, false, false) == ScreenActionPolicy.Decision.ALLOW, "labelled text child");
        check(ScreenActionPolicy.pointDecision(Arrays.asList(new ScreenActionPolicy.PointTarget("root/0", "Send")), false, "draft", true, false, false) == ScreenActionPolicy.Decision.REFUSE, "input under commit");
        check(ScreenActionPolicy.routineSearchEnter("com.app:id/search_field", "Search the web", "", true, true, true, true, false), "search Enter");
        check(ScreenActionPolicy.routineSearchEnter("", "खोजें", "", true, true, true, true, false), "Hindi search Enter");
        for (String field : new String[]{"", "Message", "Research", "Search and send", "Search password", "Search OTP", "Search payment", "Search\nnow"})
            check(!ScreenActionPolicy.routineSearchEnter("", field, "", true, true, true, true, false), "unknown/unsafe Enter: " + field);
        check(!ScreenActionPolicy.routineSearchEnter("", "Search", "Send message", true, true, true, true, false), "conflicting field");
        check(!ScreenActionPolicy.routineSearchEnter("", "Search", "", false, true, true, true, false), "not focused");
        check(!ScreenActionPolicy.routineSearchEnter("", "Search", "", true, true, true, true, true), "secret input");
        check(ScreenActionPolicy.approved("Allow", "Allow") && ScreenActionPolicy.approved(" Allow ", "Allow"), "allow");
        for (String answer : new String[]{null, "", "Deny", "allow", "yes", "Allow please"})
            check(!ScreenActionPolicy.approved(answer, "Allow"), "non-button answer");
        System.out.println("screen-action-policy=PASS (classification and explicit consent; no real screen)");
    }
}
