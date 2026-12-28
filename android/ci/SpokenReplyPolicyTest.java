package com.termant.app;

public final class SpokenReplyPolicyTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError("spoken reply policy"); }
    public static void main(String[] args) {
        check(SpokenReplyPolicy.allowed(true, true, false, false, false, false, false, "नमस्ते hello"));
        check(!SpokenReplyPolicy.allowed(false, true, false, false, false, false, false, "typed"));
        check(!SpokenReplyPolicy.allowed(true, false, false, false, false, false, false, "background"));
        check(!SpokenReplyPolicy.allowed(true, true, true, false, false, false, false, "during call"));
        check(!SpokenReplyPolicy.allowed(true, true, false, true, false, false, false, "mic active"));
        check(!SpokenReplyPolicy.allowed(true, true, false, false, true, false, false, "user"));
        check(!SpokenReplyPolicy.allowed(true, true, false, false, false, true, false, "failed"));
        check(!SpokenReplyPolicy.allowed(true, true, false, false, false, false, true, "approval"));
        check(!SpokenReplyPolicy.allowed(true, true, false, false, false, false, false, " "));
        check(SpokenReplyPolicy.visibleOrScreenTask(false, true, true, false));
        check(!SpokenReplyPolicy.visibleOrScreenTask(false, false, true, false));
        check(!SpokenReplyPolicy.visibleOrScreenTask(false, true, false, false));
        check(!SpokenReplyPolicy.visibleOrScreenTask(false, true, true, true));
        System.out.println("spoken-reply-policy=PASS");
    }
}
