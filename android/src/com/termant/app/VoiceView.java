package com.termant.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The voice screen: the orb in the middle, the words under it as they come,
 * and the two hands at the bottom — the ear, and the way the line ends.
 * The answer comes spoken; every word also stays in the chat, where the work
 * is seen and done.
 */
final class VoiceView extends LinearLayout {

    interface Host {
        void onSettings();

        /** Opens the ear (or closes it while it is open). */
        void onMic();

        /** The words are in the chat: see them there. */
        void onOpenChat();
    }

    /** The orb's own colors: the light in the middle, the line at its edge. */
    private static final int ORB_INNER = 0xFFC7CBFF, ORB_OUTER = 0xFF565CE0;
    /** The light the orb gives off, at full and at rest. */
    private static final int GLOW_FULL = 0x59565CE0, GLOW_REST = 0x26565CE0;

    private final Host host;

    private Chat chat;
    private View orb;
    private android.widget.FrameLayout halo;
    private TextView orbLabel;
    private TextView heard;
    private final android.os.Handler poller = new android.os.Handler();
    /** The pulse of the light while the ear is open. */
    private android.animation.AnimatorSet pulse;

    /** The number of the last answer that has been spoken; a new chat starts at 0. */
    private int spokenCount;

    private boolean listening;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (chat == null) return;
            update();
            poller.postDelayed(this, 500);
        }
    };

    VoiceView(Context context, Host host) {
        super(context);
        this.host = host;
        setOrientation(VERTICAL);
        setBackgroundColor(Theme.bg());

        // top bar: the way back to the chat, and the name
        LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), dp(6), dp(10), dp(6));
        ImageView back = Ui.iconButton(context, R.drawable.ic_back,
                context.getString(R.string.chat_back_description), Theme.text(), 40, 22);
        back.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                host.onOpenChat();
            }
        });
        pressScale(back);
        bar.addView(back, new LayoutParams(dp(40), dp(40)));
        TextView title = new TextView(context);
        title.setText(R.string.app_name);
        title.setTextColor(Theme.text());
        title.setTextSize(Ui.TITLE);
        title.setTypeface(Ui.medium());
        title.setSingleLine(true);
        title.setGravity(Gravity.CENTER);
        bar.addView(title, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        bar.addView(new View(context), new LayoutParams(dp(40), dp(40)));
        addView(bar);

        // the orb: a light in the middle of the screen; a tap opens the ear
        android.widget.FrameLayout middle = new android.widget.FrameLayout(context);
        halo = new android.widget.FrameLayout(context);
        GradientDrawable haloWide = oval(context, GLOW_REST);
        GradientDrawable haloMid = oval(context, GLOW_FULL);
        orb = new View(context);
        orb.setBackground(new OrbCore());
        orb.setContentDescription(context.getString(R.string.voice_tap_speak));
        orb.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Speak.speaking()) {
                    // a tap while the voice speaks: the voice stops, and the ear opens
                    Speak.stop();
                    return;
                }
                host.onMic();
            }
        });
        pressScale(orb);
        // the widest ring first, so the light falls in over the core
        halo.addView(ring(context, 230, haloWide), haloSize(dp(230), dp(230)));
        halo.addView(ring(context, 190, haloMid), haloSize(dp(190), dp(190)));
        halo.addView(orb, haloSize(dp(150), dp(150)));
        middle.addView(halo, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        addView(middle, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // what the line is doing, and the words still coming
        LinearLayout words = new LinearLayout(context);
        words.setOrientation(VERTICAL);
        words.setGravity(Gravity.CENTER_HORIZONTAL);
        words.setPadding(dp(24), 0, dp(24), dp(8));
        orbLabel = new TextView(context);
        orbLabel.setTextSize(15);
        orbLabel.setTypeface(Ui.medium());
        orbLabel.setTextColor(Theme.muted());
        orbLabel.setGravity(Gravity.CENTER);
        words.addView(orbLabel);
        heard = new TextView(context);
        heard.setTextSize(19);
        heard.setTextColor(Theme.text());
        heard.setLineSpacing(dp(4), 1);
        heard.setGravity(Gravity.CENTER);
        heard.setMaxLines(4);
        heard.setPadding(0, dp(14), 0, 0);
        heard.setVisibility(GONE);
        words.addView(heard);
        addView(words);

        // the line's two hands: the ear, and the way the call ends
        LinearLayout hands = new LinearLayout(context);
        hands.setOrientation(HORIZONTAL);
        hands.setGravity(Gravity.CENTER);
        hands.setPadding(dp(16), dp(10), dp(16), dp(18));
        hands.addView(hand(context, R.drawable.ic_mic, context.getString(R.string.ask_voice),
                Theme.surfaceHigh(), Theme.muted(), context.getString(R.string.voice_mute),
                new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (Speak.speaking()) {
                            Speak.stop();
                            return;
                        }
                        host.onMic();
                    }
                }));
        hands.addView(hand(context, R.drawable.ic_call, context.getString(R.string.voice_end_call),
                Theme.error(), 0xFFFFFFFF, context.getString(R.string.voice_end_call),
                new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        host.onOpenChat();
                    }
                }));
        addView(hands);

        refreshOrb();
    }

    /** One round button with its word under it: the ear, the way the line ends. */
    private View hand(Context context, int icon, String description, int back, int iconColor,
                      String label, OnClickListener click) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setPadding(dp(18), 0, dp(18), 0);
        ImageView b = new ImageView(context);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(back);
        b.setBackground(circle);
        b.setContentDescription(description);
        b.setImageDrawable(Ui.icon(context, icon, iconColor));
        b.setOnClickListener(click);
        pressScale(b);
        column.addView(b, new LayoutParams(dp(64), dp(64)));
        TextView word = new TextView(context);
        word.setText(label);
        word.setTextColor(Theme.muted());
        word.setTextSize(Ui.CAPTION);
        word.setGravity(Gravity.CENTER);
        word.setPadding(0, dp(8), 0, 0);
        column.addView(word);
        return column;
    }

    /** One ring of the light around the orb. */
    private View ring(Context context, int sizeDp, GradientDrawable fill) {
        View v = new View(context);
        v.setBackground(fill);
        return v;
    }

    /** A center-placed size for the rings, so they stand one over the other. */
    private android.widget.FrameLayout.LayoutParams haloSize(int w, int h) {
        return new android.widget.FrameLayout.LayoutParams(w, h, Gravity.CENTER);
    }

    /** An oval of light, ready to be a ring. */
    private GradientDrawable oval(Context context, int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    /**
     * The core of the orb: the light in the middle falling into the line at
     * its edge, the way the screen shows it.
     */
    private static final class OrbCore extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();

        @Override
        public void draw(Canvas canvas) {
            oval.set(getBounds());
            float r = Math.min(oval.width(), oval.height()) / 2f;
            if (r <= 0) return;
            if (paint.getShader() == null) {
                paint.setShader(new RadialGradient(oval.centerX(), oval.centerY(), r,
                        ORB_INNER, ORB_OUTER, Shader.TileMode.CLAMP));
            }
            canvas.drawOval(oval, paint);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /**
     * The words that are already there are history, not live answers: they are
     * not spoken again. Only what is answered after the ear has been on the
     * voice screen comes spoken.
     */
    void attach(Chat chat) {
        if (chat != null && chat != this.chat) {
            this.chat = chat;
            int answers = 0;
            for (Chat.Message m : chat.messages()) if (!m.user) answers++;
            spokenCount = answers;
        }
        poller.removeCallbacks(poll);
        poller.post(poll);
    }

    void detach() {
        if (chat != null) {
            chat = null;
        }
        poller.removeCallbacks(poll);
        setPulse(false);
        setHeard("");
    }

    // ------------------------------------------------------------ the ear

    /** The phone's ear says when it opens and closes; the light follows. */
    void setListening(boolean on) {
        if (listening == on) {
            refreshOrb();
            return;
        }
        listening = on;
        if (!on) setHeard("");
        setPulse(on);
        refreshOrb();
    }

    /** The words still coming, while the ear is open; gone when it closes. */
    void setHeard(String words) {
        if (words == null || words.isEmpty()) {
            heard.setVisibility(GONE);
        } else {
            heard.setVisibility(VISIBLE);
            heard.setText('\u201C' + words + '\u201D');
        }
    }

    /** The light moves while the ear is open, and rests when it is not. */
    private void setPulse(boolean on) {
        if (pulse != null) {
            pulse.cancel();
            pulse = null;
        }
        if (!on) {
            halo.setScaleX(1f);
            halo.setScaleY(1f);
            return;
        }
        android.animation.ObjectAnimator grow = android.animation.ObjectAnimator.ofFloat(
                halo, "scaleX", 1f, 1.07f, 1f);
        android.animation.ObjectAnimator growY = android.animation.ObjectAnimator.ofFloat(
                halo, "scaleY", 1f, 1.07f, 1f);
        grow.setDuration(1600);
        growY.setDuration(1600);
        grow.setRepeatCount(android.animation.ObjectAnimator.INFINITE);
        growY.setRepeatCount(android.animation.ObjectAnimator.INFINITE);
        pulse = new android.animation.AnimatorSet();
        pulse.playTogether(grow, growY);
        pulse.start();
    }

    /** The orb and its word: idle, open, or the line speaking. */
    private void refreshOrb() {
        String words;
        if (listening) {
            words = getContext().getString(R.string.voice_listening);
            orb.setContentDescription(getContext().getString(R.string.voice_stop));
        } else if (Speak.speaking()) {
            words = getContext().getString(R.string.voice_screen_speaking);
            orb.setContentDescription(getContext().getString(R.string.voice_speaking));
        } else {
            words = getContext().getString(R.string.voice_tap_speak);
            orb.setContentDescription(getContext().getString(R.string.voice_tap_speak));
        }
        orbLabel.setText(words);
    }

    // ------------------------------------------------------------ the line

    private void update() {
        if (chat == null || !isShown()) return;
        refreshOrb(); // the line may have begun or ended speaking
        speakNewAnswers();
    }

    /**
     * The voice screen's voice: once an answer is complete and has not been
     * spoken yet, the line says it. An answer that is still coming is not
     * spoken until it is whole; a new chat starts the count again.
     */
    private void speakNewAnswers() {
        if (chat == null || chat.isBusy() || Speak.speaking()) return;
        java.util.List<Chat.Message> ms = chat.messages();
        int answers = 0;
        for (Chat.Message m : ms) if (!m.user) answers++;
        if (answers < spokenCount) {
            spokenCount = answers;
            return;
        }
        if (answers > spokenCount) {
            Chat.Message lastMsg = ms.get(ms.size() - 1);
            if (!lastMsg.user && !lastMsg.failed && !lastMsg.text.isEmpty()) {
                Speak.speak(getContext(), lastMsg.text);
            }
            spokenCount = answers;
        }
    }

    // ------------------------------------------------------------ helpers

    private int dp(int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics());
    }

    /**
     * A press, the way the chips in the chat press: the touch is only watched,
     * never taken — a touch that is taken is a tap the button never feels.
     */
    private static void pressScale(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(80).start();
                        return false;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                    case android.view.MotionEvent.ACTION_OUTSIDE:
                        view.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                        return false;
                }
                return false;
            }
        });
    }
}
