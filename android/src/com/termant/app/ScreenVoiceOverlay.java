package com.termant.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;

/** A small, tappable stop/status control. It never captures touches outside its bounds. */
final class ScreenVoiceOverlay {
    private final Context context;
    private final Runnable stop;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final WindowManager manager;
    private TextView bubble;
    private WindowManager.LayoutParams params;
    private boolean enabled;

    ScreenVoiceOverlay(Context context, Runnable stop) {
        this.context = context;
        this.stop = stop;
        this.manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
    }

    static boolean permitted(Context c) { return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c); }

    void update(boolean on, boolean paused, String words, boolean executed) {
        final String preview = words == null ? "" : words.trim();
        main.post(() -> {
            enabled = on;
            if (!enabled || MainActivity.isOnScreen() || !permitted(context)) { remove(); return; }
            try {
                if (bubble == null) {
                    bubble = new TextView(context);
                    float d = context.getResources().getDisplayMetrics().density;
                    bubble.setGravity(Gravity.CENTER);
                    bubble.setTextColor(Color.WHITE);
                    bubble.setTextSize(13);
                    bubble.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                    bubble.setPadding((int) (12*d), (int) (9*d), (int) (12*d), (int) (9*d));
                    bubble.setOnClickListener(v -> stop.run());
                    bubble.setContentDescription(context.getString(R.string.screen_voice_stop));
                    int type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE;
                    params = new WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,
                            WindowManager.LayoutParams.WRAP_CONTENT, type,
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                            PixelFormat.TRANSLUCENT);
                    params.gravity = Gravity.TOP | Gravity.RIGHT;
                    params.x = (int) (12*d); params.y = (int) (65*d);
                    params.setTitle("Screen voice: tap to stop");
                    manager.addView(bubble, params);
                }
                int color = paused ? 0xFF616970 : executed ? 0xFF22834F : 0xFF1461B9;
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(color);
                bg.setCornerRadius(18 * context.getResources().getDisplayMetrics().density);
                bubble.setBackground(bg);
                String display = preview.length() > 48 ? preview.substring(0, 48) + "…" : preview;
                bubble.setText(display.isEmpty() ? context.getString(R.string.screen_voice_tap_stop) : display + "  ×");
            } catch (Exception e) {
                remove();
                stop.run(); // do not leave an invisible, un-stoppable microphone
            }
        });
    }

    void close() { main.post(() -> { enabled = false; remove(); }); }

    private void remove() {
        if (bubble != null) {
            try { manager.removeView(bubble); } catch (Exception ignored) { }
            bubble = null;
        }
    }
}
