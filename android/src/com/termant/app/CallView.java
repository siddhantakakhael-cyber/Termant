package com.termant.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import android.animation.ValueAnimator;

/**
 * The screen of the live call: a round orb that breathes while it listens
 * and speaks, the words of both sides as they are heard, and the button that
 * ends the call. The words are only the transcriptions; the call itself is
 * audio, the way the PC's call is.
 */
final class CallView extends FrameLayout {
    /** What the screen is doing right now. */
    static final int CONNECT = 0, LISTEN = 1, SPEAK = 2, DONE = 3;

    /** The hand that can end the call: the button on the screen asks it. */
    interface Host {
        void onEnd();
    }

    private final int INK = 0xFFE8EDF3;
    private final int MUTED = 0xFF8FA1B3;
    private final int SAID = 0xFFFFB28A;
    private final int END_BG = 0xFFC0392B, END_BG_PRESS = 0xFFD64535;

    private final Orb orb;
    private final TextView stateLine, userLine, termantLine;

    CallView(Context context) {
        super(context);
        setBackgroundColor(0xFF080A0D);
        float dp = getResources().getDisplayMetrics().density;

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        LayoutParams cl = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        cl.gravity = Gravity.CENTER;
        addView(column, cl);

        orb = new Orb(context);
        column.addView(orb, new LinearLayout.LayoutParams((int) (130 * dp), (int) (130 * dp)));

        stateLine = new TextView(context);
        stateLine.setTextColor(MUTED);
        stateLine.setTextSize(15);
        stateLine.setGravity(Gravity.CENTER);
        stateLine.setPadding((int) (24 * dp), (int) (18 * dp), (int) (24 * dp), 0);
        stateLine.setText(R.string.call_connect);
        column.addView(stateLine, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        ScrollView lines = new ScrollView(context);
        lines.setFillViewport(true);
        LinearLayout two = new LinearLayout(context);
        two.setOrientation(LinearLayout.VERTICAL);
        two.setPadding((int) (24 * dp), 0, (int) (24 * dp), (int) (24 * dp));
        lines.addView(two, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        userLine = line(context, INK);
        termantLine = line(context, SAID);
        two.addView(userLine, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        two.addView(termantLine, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, (int) (170 * dp));
        column.addView(lines, ll);

        TextView end = new TextView(context);
        end.setText(R.string.call_end);
        end.setTextColor(Color.WHITE);
        end.setTextSize(14);
        end.setGravity(Gravity.CENTER);
        end.setContentDescription(context.getString(R.string.call_end_desc));
        end.setBackground(Ui.pressable(context, END_BG, 37));
        end.setClickable(true);
        end.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (host != null) host.onEnd();
            }
        });
        column.addView(end, new LinearLayout.LayoutParams((int) (74 * dp), (int) (74 * dp)));
    }

    private Host host;

    void setHost(Host host) {
        this.host = host;
    }

    private static TextView line(Context context, int color) {
        TextView v = new TextView(context);
        v.setTextColor(color);
        v.setTextSize(15);
        v.setGravity(Gravity.CENTER);
        v.setLineSpacing(0, 1.45f);
        v.setMinHeight((int) (20 * context.getResources().getDisplayMetrics().density));
        return v;
    }

    /** The words arrive as fragments, the way the PC's call screen joins them. */
    private static void append(TextView v, String fragment) {
        String now = v.getText().toString();
        if (now.isEmpty() || now.endsWith(fragment)) return;
        v.setText(now + " " + fragment);
    }

    void state(int mode, String text) {
        orb.setMode(mode);
        if (text != null) stateLine.setText(text);
    }

    void heard(String fragment) {
        append(userLine, fragment);
    }

    void said(String fragment) {
        append(termantLine, fragment);
    }

    void done(String text) {
        state(DONE, text);
    }

    /** A new call: the old words are not this call's. */
    void fresh() {
        userLine.setText("");
        termantLine.setText("");
        stateLine.setText(R.string.call_connect);
        orb.setMode(CONNECT);
    }

    String heardText() {
        return userLine.getText().toString();
    }

    String saidText() {
        return termantLine.getText().toString();
    }

    // ------------------------------------------------------------ the orb

    /** The round thing that breathes: slow while it connects, fast while it talks. */
    private static final class Orb extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float scale = 1f;
        private int mode = CONNECT;
        private ValueAnimator pulse;

        Orb(Context context) {
            super(context);
        }

        void setMode(int mode) {
            this.mode = mode;
            int duration = mode == CONNECT ? 2600 : (mode == LISTEN || mode == SPEAK) ? 900 : 0;
            if (pulse != null) pulse.cancel();
            if (duration > 0) {
                pulse = ValueAnimator.ofFloat(1f, 1.08f);
                pulse.setDuration(duration);
                pulse.setRepeatMode(ValueAnimator.REVERSE);
                pulse.setRepeatCount(ValueAnimator.INFINITE);
                pulse.setInterpolator(new LinearInterpolator());
                pulse.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                    @Override
                    public void onAnimationUpdate(ValueAnimator animation) {
                        scale = (float) animation.getAnimatedValue();
                        invalidate();
                    }
                });
                pulse.start();
            } else {
                scale = 1f;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = Math.min(getWidth(), getHeight()) / 2f * scale;
            boolean talk = mode == LISTEN || mode == SPEAK;
            if (talk) {
                paint.setShader(new RadialGradient(cx, cy, r * 1.9f,
                        new int[]{0x59E0562A, 0x00E0562A}, new float[]{0.55f, 1f}, Shader.TileMode.CLAMP));
                canvas.drawCircle(cx, cy, r * 1.9f, paint);
            }
            paint.setShader(new RadialGradient(cx - r * 0.2f, cy - r * 0.25f, r * 1.4f,
                    new int[]{0xFFFF9A6B, 0xFFE0562A, 0xFF8C2C12}, new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, r, paint);
            paint.setShader(null);
        }
    }
}
