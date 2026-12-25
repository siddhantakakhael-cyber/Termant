package com.termant.app;

import android.content.Context;
import android.os.Looper;
import java.util.Arrays;

/** One explicit approval, bound to the unchanged safe foreground snapshot. */
final class ScreenActionApproval {
    private ScreenActionApproval() { }

    static void require(ScreenService screen, int snapshot, String action) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper())
            throw new PhoneBridge.Refused("Cannot request screen approval on the main thread.");
        TermService service = TermService.get();
        if (service == null || !valid(screen, snapshot))
            throw new PhoneBridge.Refused("Screen unavailable or changed; action not performed.");
        Context words = Lang.of(service);
        String allow = words.getString(R.string.screen_action_approve);
        String deny = words.getString(R.string.screen_action_deny);
        String answer = Ask.askPrivate(service, words.getString(R.string.screen_action_confirm, action),
                Arrays.asList(allow, deny));
        if (!ScreenActionPolicy.approved(answer, allow))
            throw new PhoneBridge.Refused("The user did not allow this screen action; it was not performed.");
        if (Thread.currentThread().isInterrupted() || !valid(screen, snapshot))
            throw new PhoneBridge.Refused("Screen changed or action cancelled; it was not performed.");
    }

    private static boolean valid(ScreenService screen, int snapshot) {
        return screen != null && ScreenService.get() == screen && !screen.isScreenBlocked()
                && ScreenSafety.sameSnapshot(snapshot, screen.screenHash());
    }
}
