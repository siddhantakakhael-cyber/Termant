package com.termant.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

/** A short, skippable launch overlay. It never owns or replaces the chat. */
final class IntroView extends View {
    private static final long DURATION = 2500;
    private final long started = SystemClock.uptimeMillis();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean finished, dismissPosted;

    IntroView(Context context) {
        super(context);
        setContentDescription("Termant introduction. Tap to skip.");
        setClickable(true);
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private float clamp(float x) { return Math.max(0f, Math.min(1f, x)); }
    private void text(Canvas c, String value, float x, float y, float size, int color, float alpha) {
        paint.clearShadowLayer();
        paint.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(dp(size));
        paint.setColor(color);
        paint.setAlpha(Math.round(255 * clamp(alpha)));
        c.drawText(value, x, y, paint);
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        long elapsed = SystemClock.uptimeMillis() - started;
        if (elapsed >= DURATION) {
            if (!dismissPosted) { dismissPosted = true; post(this::dismiss); }
            return;
        }
        float w = getWidth(), h = getHeight(), mid = h / 2f;
        float fade = elapsed > 2100 ? 1f - (elapsed - 2100) / 400f : 1f;
        c.drawColor(Color.BLACK);
        text(c, "SIDDHANTA PRESENTS", w / 2, mid - dp(72), 11, 0xffd9c28d, clamp(elapsed / 500f) * fade);
        float reveal = clamp((elapsed - 200) / 700f);
        paint.setTypeface(android.graphics.Typeface.create("sans-serif-light", 0));
        paint.setTextSize(dp(36));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(0xfff5f0e4);
        paint.setAlpha(Math.round(255 * reveal * fade));
        if (reveal < 0.95f) paint.setShadowLayer(dp(8) * (1f - reveal), 0, 0, 0xffd8bd78);
        String title = "TERMANT";
        float step = dp(27) + dp(3) * reveal;
        for (int i = 0; i < title.length(); i++) {
            c.drawText(title.substring(i, i + 1), w / 2 + (i - 3) * step, mid, paint);
        }
        paint.clearShadowLayer();
        paint.setColor(0xffc7a75d); paint.setAlpha(Math.round(220 * reveal * fade));
        c.drawRect(w / 2 - dp(62) * reveal, mid + dp(18), w / 2 + dp(62) * reveal, mid + dp(19), paint);
        text(c, "YOUR ASSISTANT, ALWAYS CLOSE", w / 2, mid + dp(47), 10, 0xffd7c7a3, reveal * fade);
        // Deterministic, gentle gold dust; no animation state survives the view.
        for (int i = 0; i < 26; i++) {
            float x = ((i * 137 + 29) % 1000) * w / 1000f;
            float y = ((i * 263 + 79) % 1000) * h / 1000f - elapsed * (0.004f + (i % 3) * 0.002f);
            paint.setColor(0xffd5b66e); paint.setAlpha(Math.round((30 + (i % 4) * 12) * fade));
            c.drawCircle(x, y, dp(i % 5 == 0 ? 1.3f : 0.7f), paint);
        }
        // The bars leave first; the overlay itself fades to reveal the live chat.
        float bars = dp(34) * (1f - clamp((elapsed - 1850) / 450f));
        paint.setColor(Color.BLACK); paint.setAlpha(255);
        c.drawRect(0, 0, w, bars, paint); c.drawRect(0, h - bars, w, h, paint);
        setAlpha(fade);
        postInvalidateOnAnimation();
    }

    private void dismiss() {
        if (finished) return;
        finished = true;
        if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(this);
    }

    @Override public boolean performClick() {
        super.performClick();
        dismiss();
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_UP) { performClick(); return true; }
        return true;
    }
}
