package com.termant.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/** A non-touchable cursor visualises real accessibility taps; it never injects input itself. */
final class ScreenPointer {
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private WindowManager manager;
    private WindowManager.LayoutParams params;
    private View view;
    private ValueAnimator animation;
    private float lastX = -1, lastY = -1;
    private volatile int serial;
    private volatile boolean pinned;

    ScreenPointer(Context context) { this.context = context; }

    void moveTo(final int x, final int y) {
        final int id = ++serial;
        main.post(new Runnable() { @Override public void run() {
            if (id != serial) return;
            try {
                if (manager == null) manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
                if (view == null) {
                    final float d = context.getResources().getDisplayMetrics().density;
                    view = new View(context) {
                        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                        @Override protected void onDraw(Canvas c) {
                            Path arrow = new Path();
                            arrow.moveTo(2*d, 2*d); arrow.lineTo(3*d, 29*d); arrow.lineTo(9*d, 23*d);
                            arrow.lineTo(14*d, 34*d); arrow.lineTo(19*d, 31*d); arrow.lineTo(14*d, 21*d);
                            arrow.lineTo(23*d, 20*d); arrow.close();
                            paint.setStyle(Paint.Style.FILL); paint.setColor(Color.WHITE); c.drawPath(arrow, paint);
                            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(2*d);
                            paint.setStrokeJoin(Paint.Join.ROUND); paint.setColor(Color.BLACK); c.drawPath(arrow, paint);
                        }
                    };
                    params = new WindowManager.LayoutParams(Math.round(28*d), Math.round(39*d),
                            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                            PixelFormat.TRANSLUCENT);
                    params.gravity = Gravity.TOP | Gravity.LEFT;
                    params.setTitle("Termant action pointer");
                    if (lastX < 0) { lastX = x - 80*d; lastY = y - 80*d; }
                    params.x = Math.round(lastX); params.y = Math.round(lastY);
                    manager.addView(view, params);
                }
                if (animation != null) animation.cancel();
                final float fromX = lastX, fromY = lastY;
                animation = ValueAnimator.ofFloat(0, 1);
                animation.setDuration(320);
                animation.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                    @Override public void onAnimationUpdate(ValueAnimator value) {
                        if (view == null || id != serial) return;
                        float a = (Float) value.getAnimatedValue();
                        params.x = Math.round(fromX + (x - fromX) * a);
                        params.y = Math.round(fromY + (y - fromY) * a);
                        try { manager.updateViewLayout(view, params); } catch (Exception ignored) { }
                    }
                });
                lastX = x; lastY = y;
                animation.start();
                Log.i("Termant", "screen pointer: moving to actual tap");
            } catch (Exception e) {
                Log.w("Termant", "screen pointer unavailable", e);
                remove();
            }
        }});
    }

    void clicked() {
        final int id = serial;
        main.post(new Runnable() { @Override public void run() {
            if (view == null || id != serial) return;
            final View arrow = view;
            arrow.animate().scaleX(0.78f).scaleY(0.78f).setDuration(90).withEndAction(new Runnable() {
                @Override public void run() {
                    if (view == arrow && id == serial) arrow.animate().scaleX(1f).scaleY(1f).setDuration(100).start();
                }
            }).start();
        }});
    }

    void setPinned(boolean value) { pinned = value; }

    void finish() {
        if (pinned) return;
        final int id = serial;
        main.postDelayed(new Runnable() { @Override public void run() { if (id == serial) remove(); }}, 1100);
    }

    void close() {
        pinned = false;
        ++serial;
        main.post(new Runnable() { @Override public void run() { remove(); }});
    }

    private void remove() {
        if (animation != null) { animation.cancel(); animation = null; }
        if (view != null) {
            try { manager.removeView(view); } catch (Exception ignored) { }
            view = null;
        }
    }
}
