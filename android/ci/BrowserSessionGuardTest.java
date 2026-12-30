package com.termant.app;

/** Host JVM tests; no Android or browser needed. */
public final class BrowserSessionGuardTest {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static void rejects(Runnable action) {
        try { action.run(); throw new AssertionError("Expected rejection"); }
        catch (IllegalStateException expected) { }
    }
    public static void main(String[] args) {
        BrowserSessionGuard guard = new BrowserSessionGuard();
        rejects(() -> guard.requireOwner("a"));
        guard.claim("a"); guard.claim("a");
        rejects(() -> guard.claim("b"));
        rejects(() -> guard.requireOwner("b"));
        long first = guard.pageGeneration("a");
        guard.requireSnapshot("a", first);
        rejects(() -> guard.requireSnapshot("b", first));
        guard.beginApproval("a", first, "approve-1");
        rejects(() -> guard.beginApproval("a", first, "other"));
        check(!guard.consumeApproval("a", first, "wrong"), "wrong ID consumed approval");
        guard.onNavigate();
        check(guard.pendingApprovalId() == null, "navigation retained approval");
        rejects(() -> guard.requireSnapshot("a", first));
        rejects(() -> guard.consumeApproval("a", first, "approve-1"));
        long takeover = guard.pageGeneration("a");
        guard.beginApproval("a", takeover, "approve-2");
        guard.onNavigate(); // takeover / owner task cancellation
        check(guard.pendingApprovalId() == null, "takeover retained approval");
        rejects(() -> guard.requireSnapshot("a", takeover));
        long afterTakeover = guard.pageGeneration("a");
        guard.beginApproval("a", afterTakeover, "approve-3");
        check(guard.consumeApproval("a", afterTakeover, "approve-3"), "valid approval rejected");
        check(!guard.consumeApproval("a", afterTakeover, "approve-3"), "approval reused");
        guard.beginApproval("a", afterTakeover, "approve-4");
        guard.cancelAll(); // stop
        check(guard.pendingApprovalId() == null, "stop retained approval");
        rejects(() -> guard.requireOwner("a"));
        guard.claim("b");
        check(guard.pageGeneration("b") > afterTakeover, "generation reused after stop");
        rejects(() -> guard.requireSnapshot("b", afterTakeover));
        System.out.println("BrowserSessionGuard: PASS");
    }
}
