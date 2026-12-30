package com.termant.app;

/**
 * In-memory ownership and generation checks for a single browser session.
 * The guard does not authenticate callers; the bridge must bind a trusted run
 * identity to its conversation before using it. All transitions are atomic.
 */
final class BrowserSessionGuard {
    private String ownerConversationId;
    private long pageGeneration;
    private String pendingApprovalId;
    private boolean exhausted;

    synchronized void claim(String conversationId) {
        if (conversationId == null || conversationId.isEmpty()) throw new IllegalArgumentException("Missing conversation ID");
        if (exhausted) throw new IllegalStateException("Browser session exhausted");
        if (ownerConversationId != null && !ownerConversationId.equals(conversationId))
            throw new IllegalStateException("Browser session belongs to another conversation");
        ownerConversationId = conversationId;
    }

    synchronized void requireOwner(String conversationId) {
        if (exhausted || ownerConversationId == null || !ownerConversationId.equals(conversationId))
            throw new IllegalStateException("Browser session belongs to another conversation or is closed");
    }

    synchronized long pageGeneration(String conversationId) {
        requireOwner(conversationId);
        return pageGeneration;
    }

    synchronized void requireSnapshot(String conversationId, long generation) {
        requireOwner(conversationId);
        if (generation != pageGeneration) throw new IllegalStateException("Browser snapshot is stale");
    }

    /** Call for navigation, takeover and task cancellation before any action can run. */
    synchronized void onNavigate() {
        pendingApprovalId = null;
        advance();
    }

    synchronized void beginApproval(String conversationId, long generation, String approvalId) {
        requireSnapshot(conversationId, generation);
        if (approvalId == null || approvalId.isEmpty()) throw new IllegalArgumentException("Missing approval ID");
        if (pendingApprovalId != null) throw new IllegalStateException("Another approval is pending");
        pendingApprovalId = approvalId;
    }

    /** Consume once; caller must still revalidate the live document and target. */
    synchronized boolean consumeApproval(String conversationId, long generation, String approvalId) {
        requireSnapshot(conversationId, generation);
        if (approvalId == null || !approvalId.equals(pendingApprovalId)) return false;
        pendingApprovalId = null;
        return true;
    }

    synchronized String pendingApprovalId() { return pendingApprovalId; }

    synchronized void cancelAll() {
        pendingApprovalId = null;
        ownerConversationId = null;
        advance();
    }

    private void advance() {
        if (pageGeneration == Long.MAX_VALUE) {
            // Do not wrap to a generation that may have been handed out before.
            exhausted = true; ownerConversationId = null; pendingApprovalId = null;
        } else pageGeneration++;
    }
}
