package com.termant.app;

/** Conservative rules for automatic playback of a voice-request answer. */
final class SpokenReplyPolicy {
    private SpokenReplyPolicy() { }
    /** An explicitly spoken screen-control task may continue in the other app, but never on a locked/protected screen. */
    static boolean visibleOrScreenTask(boolean foreground, boolean explicitVoice, boolean screenControl, boolean protectedScreen) {
        return foreground || (explicitVoice && screenControl && !protectedScreen);
    }
    static boolean allowed(boolean spoken, boolean foreground, boolean call, boolean microphone,
                           boolean user, boolean failed, boolean approvalPending, String text) {
        return spoken && foreground && !call && !microphone && !user && !failed && !approvalPending
                && text != null && !text.trim().isEmpty();
    }
}
