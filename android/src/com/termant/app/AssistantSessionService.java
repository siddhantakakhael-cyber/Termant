package com.termant.app;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.service.voice.VoiceInteractionSessionService;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

/** System-bound session with an interactive bottom strip and no always-on recognition. */
public final class AssistantSessionService extends VoiceInteractionSessionService {
    @Override public VoiceInteractionSession onNewSession(Bundle args) {
        return new Session(this);
    }
    private static final class Session extends VoiceInteractionSession {
        private final AssistantSessionService service;
        private View bar;
        Session(AssistantSessionService service) { super(service); this.service = service; }
        @Override public View onCreateContentView() {
            FrameLayout root = new FrameLayout(service);
            bar = AssistantBar.create(service, () -> {
                Intent entry = new Intent(service, AssistantEntryActivity.class);
                try {
                    if (Build.VERSION.SDK_INT >= 26) startAssistantActivity(entry);
                    else service.startActivity(entry.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    finish();
                } catch (RuntimeException e) {
                    android.widget.Toast.makeText(service, R.string.assistant_open_failed, android.widget.Toast.LENGTH_LONG).show();
                }
            }, this::finish);
            FrameLayout.LayoutParams size = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.round(64 * service.getResources().getDisplayMetrics().density), Gravity.BOTTOM);
            int margin = Math.round(8 * service.getResources().getDisplayMetrics().density);
            size.setMargins(margin, 0, margin, margin);
            root.addView(bar, size);
            return root;
        }
        @Override public void onShow(Bundle args, int flags) {
            super.onShow(args, flags);
            Window window = getWindow().getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_SECURE);
            }
        }
        @Override public void onComputeInsets(Insets out) {
            super.onComputeInsets(out);
            if (bar == null || !bar.isAttachedToWindow()) return;
            int[] where = new int[2];
            bar.getLocationInWindow(where);
            out.touchableInsets = Insets.TOUCHABLE_INSETS_REGION;
            out.touchableRegion.set(new Rect(where[0], where[1], where[0] + bar.getWidth(), where[1] + bar.getHeight()));
        }
    }
}
