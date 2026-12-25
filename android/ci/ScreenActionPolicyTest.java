package com.termant.app;

/** Classifier and consent tests only; does not touch Android or click a screen. */
public final class ScreenActionPolicyTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        for (String label : new String[]{null, "", "   ", "Send", "SEND MESSAGE", "Delete account",
                "Pay now", "Allow access", "Confirm", "Install", "Log out", "Reset phone",
                "भेजें", "भेजिए", "हटाएँ", "मिटाएं", "भुगतान", "अनुमति", "हाँ", "send\nnow",
                "Ｓｅｎｄ", "Se\u200bnd", "Sign in", "डिलीट"}) {
            check(ScreenActionPolicy.needsTapApproval(label), "approval missed: " + label);
        }
        for (String label : new String[]{"Settings", "Camera", "Network & internet", "Search settings", "Sender profile"})
            check(!ScreenActionPolicy.needsTapApproval(label), "unexpected approval: " + label);
        check(ScreenActionPolicy.approved("Allow", "Allow"), "allow not accepted");
        check(ScreenActionPolicy.approved(" Allow ", "Allow"), "trimmed button not accepted");
        for (String answer : new String[]{null, "", "Deny", "allow", "yes", "Allow please"})
            check(!ScreenActionPolicy.approved(answer, "Allow"), "non-button answer accepted");
        check(!ScreenActionPolicy.approved("", ""), "empty approval accepted");
        System.out.println("screen-action-policy=PASS (classifier and explicit approval; no Android UI)");
    }
}
