package com.termant.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The little pill that stands in the status bar, centred on the camera
 * punch-hole: it says, at a glance and from any app, what the agent is doing.
 *
 * - RETRYING: a model keeps failing; the seconds to the next provider tick
 *   down, and the square stops the turn outright;
 * - RUNNING: the terminal or the screen is worked on;
 * - APPROVAL: a command that destroys things waits for a tap: the cross
 *   denies it, the check lets it go;
 * - DONE: the work ended; the word of the result stands for a moment.
 *
 * The pill belongs to the screen-control service when there is one (it needs
 * nothing more); without it, it asks Android's "display over other apps".
 * Without either, it simply is not there. Everything runs on the main thread.
 */
final class Capsule {
    static final int IDLE = 0, RETRYING = 1, RUNNING = 2, APPROVAL = 3, DONE = 4,
            VOICE = 5, VOICE_PAUSED = 6, VOICE_ACTION = 7;
    /** How long the word of a finished work stands. */
    static final long DONE_STAYS_MS = 4_000;

    private static final int WHITE = 0xFFFFFFFF, BLACK = 0xFF000000,
            PURPLE = 0xFFB49BFF, BLUE = 0xFF4C6FFF, GREEN = 0xFF31C96E, ORANGE = 0xFFFFA02E;

    private static final Handler main = new Handler(Looper.getMainLooper());

    // What the agent says right now; the pill and the chat both read from here.
    private static int state = IDLE;
    private static String words = "";
    /** When the retry runs out (the clock that counts since the phone started). */
    private static long retryUntil = 0;
    /** Until when the word of a finished work stands. */
    private static long doneUntil = 0;

    private static boolean watching;
    private static CapsuleWindow window;

    private static final Runnable tick = new Runnable() {
        @Override
        public void run() {
            sync();
            if (state != IDLE || window != null) {
                main.postDelayed(this, 300);
            } else {
                watching = false;
            }
        }
    };

    private Capsule() {
    }

    // ------------------------------------------------------------ what the agent says

    private static void say(final int s, final String w, final long until, final long untilDone) {
        main.post(new Runnable() {
            @Override
            public void run() {
                state = s;
                words = w == null ? "" : w;
                retryUntil = until;
                doneUntil = untilDone;
                wake();
            }
        });
    }

    /** The turn stops being worth watching. */
    static void idle() {
        say(IDLE, "", 0, 0);
    }

    /** Terminal or screen work goes on. */
    static void running() {
        say(RUNNING, "", 0, 0);
    }

    /** A model fails over and over; the line moves on when the seconds run out. */
    static void retrying(long until) {
        say(RETRYING, "", until, 0);
    }

    /** A command that destroys things waits for the user's tap. */
    static void approval(final String command) {
        say(APPROVAL, shortCommand(command), 0, 0);
    }

    /** The work ended; the word of the result stands for a moment. */
    static void done(String result) {
        say(DONE, result == null ? "" : result, 0, SystemClock.elapsedRealtime() + DONE_STAYS_MS);
    }

    /** Voice automation: animated eyes and the newest Vosk partial, with no speech output. */
    static void voiceListening(String partial) {
        say(VOICE, partial == null ? "Listening…" : partial, 0, 0);
    }

    static void voicePaused(String message) {
        say(VOICE_PAUSED, message == null || message.trim().isEmpty() ? "Paused" : message, 0, 0);
    }

    static void voiceStopped() {
        main.post(new Runnable() {
            @Override public void run() {
                if (state == VOICE || state == VOICE_PAUSED || state == VOICE_ACTION) {
                    state = IDLE;
                    words = "";
                    retryUntil = 0;
                    doneUntil = 0;
                    wake();
                }
            }
        });
    }

    static void voiceAction(String detail) {
        say(VOICE_ACTION, detail == null || detail.trim().isEmpty() ? "Done" : detail,
                0, SystemClock.elapsedRealtime() + 1_200);
    }

    /** The user's tap on the pill's own buttons. */
    static void approve(boolean allow) {
        if (state != APPROVAL) return;
        Log.i("Termant", "capsule: approval " + (allow ? "allowed" : "denied") + " (" + words + ")");
        say(IDLE, "", 0, 0);
        TermService service = TermService.get();
        if (service != null && service.chat != null) service.chat.approve(allow);
    }

    static void stop() {
        Log.i("Termant", "capsule: stopped by the user");
        say(IDLE, "", 0, 0);
        TermService service = TermService.get();
        if (service != null && service.chat != null) service.chat.stop();
    }

    private static void wake() {
        if (!watching) {
            watching = true;
            main.removeCallbacks(tick);
            main.post(tick);
        }
    }

    private static String shortCommand(String command) {
        String c = command == null ? "" : command.trim();
        if (c.length() > 14) c = c.substring(0, 13) + "…";
        return c;
    }

    // ------------------------------------------------------------ the pill itself

    private static void sync() {
        if (state == DONE && SystemClock.elapsedRealtime() >= doneUntil) {
            state = IDLE;
        }
        if (state == VOICE_ACTION && SystemClock.elapsedRealtime() >= doneUntil) {
            state = VOICE;
            words = "Listening…";
            doneUntil = 0;
        }
        if (state == RETRYING && SystemClock.elapsedRealtime() >= retryUntil) {
            // the line has moved on behind the pill; what it saw last still stands
            state = RUNNING;
        }
        if (state == IDLE) {
            if (window != null) removeWindow();
            return;
        }
        TermService service = TermService.get();
        Context hostFallback = service != null ? service : VoiceControlBridge.voiceServiceContext();
        boolean voiceState = state == VOICE || state == VOICE_PAUSED || state == VOICE_ACTION;
        boolean accessibilityHost = ScreenService.get() != null || VoiceControlBridge.screenReaderContext() != null;
        boolean allowed = hostFallback != null
                && (accessibilityHost || Overlay.allowed(hostFallback))
                && (voiceState || Config.capsule(hostFallback));
        // the big card off-screen already says it all: the pill steps aside,
        // except for the one thing that must not wait (the approval)
        if (Overlay.isShown() && state != APPROVAL && state != VOICE && state != VOICE_PAUSED && state != VOICE_ACTION) allowed = false;
        if (window != null && !allowed) removeWindow();
        if (allowed) {
            if (window == null) tryAddWindow(hostFallback);
            if (window != null) window.refresh();
        }
    }

    private static void tryAddWindow(Context fallback) {
        try {
            Context reader = VoiceControlBridge.screenReaderContext();
            Context host = ScreenService.get() != null ? ScreenService.get()
                    : reader != null ? reader : fallback;
            boolean accessibilityOverlay = host instanceof android.accessibilityservice.AccessibilityService;
            if (!accessibilityOverlay && !Overlay.allowed(host)) return;
            int type = accessibilityOverlay ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                    : Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            window = new CapsuleWindow(host, type);
        } catch (Exception e) {
            Log.e("Termant", "capsule: cannot be shown", e);
            window = null;
        }
    }

    private static void removeWindow() {
        if (window == null) return;
        try {
            window.windows.removeView(window.pill);
        } catch (Exception e) {
            // the window went away with the service that owned it
        }
        window = null;
    }

    /** The pill: black, as high as the status bar, centred over the camera. */
    private static final class CapsuleWindow {
        final Context context;
        final WindowManager windows;
        final WindowManager.LayoutParams params;
        final LinearLayout pill;
        final LinearLayout left;
        final LinearLayout right;
        final float px;
        int shown = -1;
        int shownSeconds = -1;
        String shownWords = "";

        CapsuleWindow(Context host, int type) {
            context = new android.view.ContextThemeWrapper(Lang.wrap(host), android.R.style.Theme_DeviceDefault);
            windows = (WindowManager) host.getSystemService(Context.WINDOW_SERVICE);
            px = host.getResources().getDisplayMetrics().density;
            params = new WindowManager.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(36 * px), type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            params.y = 0;
            params.setTitle("Termant capsule");

            pill = new LinearLayout(context);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            pill.setMinimumWidth((int) (224 * px));
            GradientDrawable back = new GradientDrawable();
            back.setColor(BLACK);
            back.setCornerRadius(18 * px);
            pill.setBackground(back);
            pill.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    if (state == VOICE || state == VOICE_PAUSED || state == VOICE_ACTION) {
                        VoiceControlBridge.toggleVoice(context.getApplicationContext());
                        view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                    }
                }
            });

            left = new LinearLayout(context);
            left.setOrientation(LinearLayout.HORIZONTAL);
            left.setGravity(Gravity.CENTER_VERTICAL);
            left.setPadding((int) (14 * px), 0, 0, 0);
            pill.addView(left, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

            // the camera stands in the middle of the pill, above everything:
            // a fixed space it keeps to itself
            pill.addView(new View(context), new LinearLayout.LayoutParams((int) (30 * px), ViewGroup.LayoutParams.MATCH_PARENT));

            right = new LinearLayout(context);
            right.setOrientation(LinearLayout.HORIZONTAL);
            right.setGravity(Gravity.CENTER_VERTICAL);
            right.setPadding(0, 0, (int) (14 * px), 0);
            pill.addView(right, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

            windows.addView(pill, params);
            Log.i("Termant", "capsule: shown");
        }

        void refresh() {
            int seconds = state == RETRYING
                    ? (int) Math.ceil(Math.max(0, retryUntil - SystemClock.elapsedRealtime()) / 1000f)
                    : -1;
            if (shown == state && shownWords.equals(words) && shownSeconds == seconds) return;
            shown = state;
            shownWords = words;
            shownSeconds = seconds;
            left.removeAllViews();
            right.removeAllViews();
            boolean voiceState = state == VOICE || state == VOICE_PAUSED || state == VOICE_ACTION;
            right.setOrientation(voiceState ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            right.setGravity(voiceState ? Gravity.CENTER_VERTICAL | Gravity.LEFT : Gravity.CENTER_VERTICAL);
            params.height = Math.round((voiceState ? 54 : 36) * px);
            boolean voiceTouch = state == VOICE || state == VOICE_PAUSED || state == VOICE_ACTION;
            params.flags = (params.flags & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                    | (state == APPROVAL || voiceTouch ? 0 : WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            try {
                windows.updateViewLayout(pill, params);
            } catch (Exception e) {
                // gone meanwhile
            }
            if (state == RETRYING) {
                add(left, icon(R.drawable.ic_sparkle, PURPLE), 20);
                add(left, label(String.valueOf(seconds), WHITE, true), 0);
                add(right, round(R.drawable.ic_stop, PURPLE, context.getString(R.string.chat_stop),
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                Capsule.stop();
                            }
                        }), 26);
            } else if (state == RUNNING) {
                add(left, icon(R.drawable.ic_terminal, WHITE), 20);
                add(right, statusDot(BLUE), 12);
            } else if (state == VOICE || state == VOICE_PAUSED || state == VOICE_ACTION) {
                add(left, eyes(state == VOICE_PAUSED ? 0xFF777777 : state == VOICE_ACTION ? GREEN : BLUE), 34);
                String status = state == VOICE ? "Listening · tap to pause"
                        : state == VOICE_PAUSED ? "Paused · tap to resume" : "Action done";
                add(right, label(status, state == VOICE_PAUSED ? 0xFF9AA8C0 : WHITE, false), 0);
                if (state == VOICE) add(right, label(words.isEmpty() ? "Listening…" : words, WHITE, false), 0);
                else if (state == VOICE_PAUSED && !words.equals("Paused")) add(right, label(words, WHITE, false), 0);
            } else if (state == APPROVAL) {
                View dot = new View(context);
                GradientDrawable d = new GradientDrawable();
                d.setColor(ORANGE);
                d.setCornerRadius(4 * px);
                dot.setBackground(d);
                left.addView(dot, new LinearLayout.LayoutParams((int) (8 * px), (int) (8 * px)));
                gap(left, 7);
                add(left, label(words, WHITE, true), 0);
                gap(right, 4);
                add(right, round(R.drawable.ic_close, 0xFF2A2A2A, context.getString(R.string.approve_deny),
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                approve(false);
                            }
                        }), 26);
                gap(right, 4);
                add(right, round(R.drawable.ic_check, BLUE, context.getString(R.string.approve_allow),
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                approve(true);
                            }
                        }), 26);
            } else if (state == DONE) {
                add(left, icon(R.drawable.ic_check, GREEN), 17);
                gap(left, 7);
                add(left, label(words, WHITE, false), 0);
            }
        }

        private View statusDot(int color) {
            View dot = new View(context);
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            shape.setColor(color);
            dot.setBackground(shape);
            dot.setMinimumHeight((int) (7 * px));
            return dot;
        }

        /** Two calm eyes identify the Vosk voice-control session. */
        private View eyes(final int eyeColor) {
            View view = new View(context) {
                private final Paint eye = new Paint(Paint.ANTI_ALIAS_FLAG);
                private final Paint pupil = new Paint(Paint.ANTI_ALIAS_FLAG);
                {
                    eye.setColor(0xFFEAF2FF);
                    pupil.setColor(eyeColor);
                }
                @Override protected void onDraw(Canvas canvas) {
                    float cy = getHeight() / 2f;
                    float cx1 = getWidth() * .34f;
                    float cx2 = getWidth() * .70f;
                    float r = 5f * px;
                    canvas.drawCircle(cx1, cy, r, eye);
                    canvas.drawCircle(cx2, cy, r, eye);
                    canvas.drawCircle(cx1 + px, cy, 2.5f * px, pupil);
                    canvas.drawCircle(cx2 + px, cy, 2.5f * px, pupil);
                }
            };
            view.setMinimumHeight((int) (20 * px));
            return view;
        }

        private void add(LinearLayout row, View child, int dp) {
            int width = dp > 0 ? (int) (dp * px) : ViewGroup.LayoutParams.WRAP_CONTENT;
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            row.addView(child, size);
        }

        private void gap(LinearLayout row, int dp) {
            row.addView(new View(context), new LinearLayout.LayoutParams((int) (dp * px), ViewGroup.LayoutParams.MATCH_PARENT));
        }

        private View icon(int drawable, int color) {
            ImageView i = new ImageView(context);
            i.setImageDrawable(Ui.icon(context, drawable, color));
            return i;
        }

        private TextView label(String text, int color, boolean bold) {
            TextView t = new TextView(context);
            t.setText(text);
            t.setTextColor(color);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            t.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setMaxWidth((int) (172 * px)); // wider text room, while keeping the camera centered
            return t;
        }

        /** A round button on the pill: the stop, the cross, the check. */
        private View round(int drawable, int background, String description, View.OnClickListener click) {
            LinearLayout wrap = new LinearLayout(context);
            wrap.setGravity(Gravity.CENTER);
            GradientDrawable back = new GradientDrawable();
            back.setColor(background);
            back.setCornerRadius(13 * px);
            wrap.setBackground(back);
            ImageView b = new ImageView(context);
            b.setImageDrawable(Ui.icon(context, drawable, 0xFFFFFFFF));
            b.setPadding((int) (6 * px), (int) (6 * px), (int) (6 * px), (int) (6 * px));
            wrap.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            wrap.setContentDescription(description);
            if (click != null) wrap.setOnClickListener(click);
            return wrap;
        }
    }
}
