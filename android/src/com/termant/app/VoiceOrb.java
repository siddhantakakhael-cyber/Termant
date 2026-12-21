package com.termant.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;

/** Red-hot voice indicator. Drawing stops whenever the view is not visible. */
final class VoiceOrb extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean active;

    VoiceOrb(Context context) {
        super(context);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void setActive(boolean on) {
        active = on;
        setVisibility(on ? VISIBLE : GONE);
        if (on) invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!active) return;
        boolean animate = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
        float pulse = animate ? (float) Math.sin(SystemClock.uptimeMillis() / 260.0) : 0;
        float x = getWidth() / 2f, y = getHeight() / 2f;
        float r = Math.min(x, y) * (0.83f + pulse * 0.06f);
        paint.setShader(new RadialGradient(x, y, r, new int[]{
                0xFFFFF5B0, 0xFFFF9B21, 0xFFE51C18, 0xAA790009, 0x00790009
        }, new float[]{0, 0.20f, 0.43f, 0.70f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(x, y, r, paint);
        paint.setShader(null);
        if (animate && isShown() && getWindowVisibility() == VISIBLE) postInvalidateDelayed(45);
    }
}
