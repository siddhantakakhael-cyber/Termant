package com.termant.app;

/** Conservative rules for automatic playback of a voice-request answer. */
final class SpokenReplyPolicy {
    private SpokenReplyPolicy() { }
    static boolean allowed(boolean spoken, boolean foreground, boolean call, boolean microphone,
                           boolean user, boolean failed, boolean approvalPending, String text) {
        return spoken && foreground && !call && !microphone && !user && !failed && !approvalPending
                && text != null && !text.trim().isEmpty();
    }
}
