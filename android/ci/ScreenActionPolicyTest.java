package com.termant.app;

/** Classifier and consent tests only; does not touch Android or click a screen. */
public final class ScreenActionPolicyTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        for (String label : new String[]{null, "", "   ", "Send", "SEND MESSAGE", "Delete account",
                "Pay now", "Allow access", "Confirm", "Install", "Log out", "Reset phone",
                "भेजें", "भेजिए", "हटाएँ", "मिटाएं", "भुगतान", "अनुमति", "send\nnow",
                "Ｓｅｎｄ", "Se\u200bnd", "Sign in", "डिलीट"}) {
            check(ScreenActionPolicy.needsTapApproval(label), "approval missed: " + label);
        }
        for (String label : new String[]{"Settings", "Camera", "Network & internet", "Search settings", "Sender profile",
                "Next", "Continue", "OK", "Yes", "Clear", "Save", "हाँ"})
            check(!ScreenActionPolicy.needsTapApproval(label), "unexpected approval: " + label);
        for (String label : new String[]{"Delete account", "Clear data", "Save password", "Send message"})
            check(ScreenActionPolicy.seriousContext(label), "serious context missed: " + label);
        check(ScreenActionPolicy.contextDependent("Next") && ScreenActionPolicy.contextDependent("हाँ"), "generic button not identified");
        check(!ScreenActionPolicy.needsPointApproval(java.util.Arrays.asList("Search"), false), "routine point needs approval");
        check(!ScreenActionPolicy.needsPointApproval(java.util.Arrays.asList("Next"), false), "routine Next needs approval");
        check(ScreenActionPolicy.needsPointApproval(java.util.Arrays.asList("Next"), true), "serious confirmation missed");
        check(ScreenActionPolicy.needsPointApproval(java.util.Arrays.asList("Delete account"), false), "serious point missed");
        check(ScreenActionPolicy.needsPointApproval(java.util.Collections.<String>emptyList(), false), "unknown point accepted");
        check(ScreenActionPolicy.needsPointApproval(java.util.Arrays.asList("Search", "Delete"), false), "overlap accepted");
        check(ScreenActionPolicy.needsPointApproval(java.util.Arrays.asList(""), false), "unlabelled point accepted");
        ScreenActionPolicy.PointTarget parent = new ScreenActionPolicy.PointTarget("root/0", "Settings");
        ScreenActionPolicy.PointTarget child = new ScreenActionPolicy.PointTarget("root/0/1", "Search");
        check(!ScreenActionPolicy.pointNeedsApproval(java.util.Arrays.asList(parent, child), false), "nested routine controls asked");
        check(!ScreenActionPolicy.pointNeedsApproval(java.util.Arrays.asList(new ScreenActionPolicy.PointTarget("root/0", ""), child), false), "blank container asked");
        check(ScreenActionPolicy.pointNeedsApproval(java.util.Arrays.asList(parent, new ScreenActionPolicy.PointTarget("root/0/1", "")), false), "unlabelled child accepted");
        check(ScreenActionPolicy.pointNeedsApproval(java.util.Arrays.asList(new ScreenActionPolicy.PointTarget("root/0", "Delete account"), child), false), "dangerous parent accepted");
        check(ScreenActionPolicy.pointNeedsApproval(java.util.Arrays.asList(parent, child, new ScreenActionPolicy.PointTarget("root/0/2", "Camera")), false), "overlapping siblings accepted");
        check(ScreenActionPolicy.pointNeedsApproval(java.util.Arrays.asList(parent, new ScreenActionPolicy.PointTarget("root/0/1", "Next")), true), "nested serious confirmation accepted");
        check(ScreenActionPolicy.approved("Allow", "Allow"), "allow not accepted");
        check(ScreenActionPolicy.approved(" Allow ", "Allow"), "trimmed button not accepted");
        for (String answer : new String[]{null, "", "Deny", "allow", "yes", "Allow please"})
            check(!ScreenActionPolicy.approved(answer, "Allow"), "non-button answer accepted");
        check(!ScreenActionPolicy.approved("", ""), "empty approval accepted");
        System.out.println("screen-action-policy=PASS (classifier and explicit approval; no Android UI)");
    }
}
