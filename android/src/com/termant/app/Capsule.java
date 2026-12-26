package com.termant.app;

import android.content.Context;
import android.content.Intent;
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

import java.util.List;

/**
 * The little pill that stands in the status bar, centred on the camera
 * punch-hole: it says, at a glance and from any app, what the agent is doing.
 *
 * - RETRYING: a model keeps failing; the seconds to the next provider tick
 *   down, and the square stops the turn outright;
 * - RUNNING: the terminal or the screen is worked on, with the short words
 *   of the task inside the pill;
 * - APPROVAL: a command that destroys things waits for a tap: the cross
 *   denies it, the check lets it go;
 * - DONE: the work ended; the word of the result stands for a moment.
 *
 * Three taps on the pill open it fully: the chat so far, a way into
 * Settings, the persona and the user's name. One tap brings Termant back.
 *
 * The pill belongs to the screen-control service when there is one (it needs
 * nothing more); without it, it asks Android's "display over other apps".
 * Without either, it simply is not there. Everything runs on the main thread.
 */
final class Capsule {
    static final int IDLE = 0, RETRYING = 1, RUNNING = 2, APPROVAL = 3, DONE = 4, LISTENING = 5;
    /** How long the word of a finished work stands. */
    static final long DONE_STAYS_MS = 10_000;

    private static final int WHITE = 0xFFFFFFFF, BLACK = 0xFF000000,
            PURPLE = 0xFFB49BFF, BLUE = 0xFF4C6FFF, GREEN = 0xFF31C96E, ORANGE = 0xFFFFA02E;

    private static final Handler main = new Handler(Looper.getMainLooper());

    // What the agent says right now; the pill and the chat both read from here.
    private static int state = IDLE;
    private static String words = "";
    private static boolean voiceOn;
    private static String voiceWords = "";
    private static String approvalCommand = "", approvalChat = "", runningChat = "";
    /** When the retry runs out (the clock that counts since the phone started). */
    private static long retryUntil = 0;
    /** Until when the word of a finished work stands. */
    private static long doneUntil = 0;

    private static boolean watching;
    private static volatile CapsuleWindow window;

    private static final Runnable tick = new Runnable() {
        @Override
        public void run() {
            sync();
            if (state != IDLE || voiceOn || window != null) main.postDelayed(this, 300);
            else watching = false; // nothing to watch; the next word starts it again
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

    /** The live words are independent of task/approval state and never replace an approval. */
    static void voice(final boolean on, final String text) {
        main.post(new Runnable() { @Override public void run() {
            voiceOn = on;
            voiceWords = text == null ? "" : text;
            wake();
        }});
    }

    /** The turn stops being worth watching. */
    static void idle() {
        say(IDLE, "", 0, 0);
    }

    /** Terminal or screen work goes on; "w" is the short word of the task. */
    static void running(final String w, final String chatId) {
        main.post(new Runnable() { @Override public void run() {
            runningChat = chatId;
            state = RUNNING;
            words = w == null ? "" : w;
            retryUntil = 0;
            wake();
        }});
    }

    /** A model fails over and over; the line moves on when the seconds run out. */
    static void retrying(final long until, final String chatId) {
        main.post(new Runnable() { @Override public void run() {
            runningChat = chatId;
            state = RETRYING;
            words = "";
            retryUntil = until;
            wake();
        }});
    }

    /** A command that destroys things waits for the user's tap. */
    static void approval(final String command, final String chatId) {
        main.post(new Runnable() { @Override public void run() {
            approvalCommand = command == null ? "" : command;
            approvalChat = chatId == null ? "" : chatId;
            state = APPROVAL;
            words = shortCommand(approvalCommand);
            wake();
        }});
    }

    /** The work ended; the word of the result stands for a moment. */
    static void done(String result) {
        say(DONE, result == null ? "" : result, 0, SystemClock.elapsedRealtime() + DONE_STAYS_MS);
    }

    /** The user's tap on the pill's own buttons. */
    static void approve(boolean allow) {
        if (state != APPROVAL) return;
        TermService service = TermService.get();
        List<Chat.Message> messages = service == null || service.chat == null ? null : service.chat.messages();
        Chat.Message last = messages == null || messages.isEmpty() ? null : messages.get(messages.size() - 1);
        // A different chat may now be on screen: never approve a different or stale command.
        if (service == null || service.chat == null || !service.chat.id().equals(approvalChat)
                || last == null || !approvalCommand.equals(last.approve)) {
            if (service != null) openApp(service);
            return;
        }
        Log.i("Termant", "capsule: approval " + (allow ? "allowed" : "denied"));
        say(IDLE, "", 0, 0);
        service.chat.approve(allow);
    }

    static void stop() {
        Log.i("Termant", "capsule: stopped by the user");
        say(IDLE, "", 0, 0);
        TermService service = TermService.get();
        if (service != null && service.chat != null && !runningChat.isEmpty()) service.chat.stopTask(runningChat);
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

    /** Whether Android would let the pill be shown at all right now. */
    private static boolean canShow() {
        TermService service = TermService.get();
        return service != null
                && !MainActivity.isOnScreen()
                && !CallActivity.blocksAgentCapsule()
                && (ScreenService.get() != null || Overlay.allowed(service))
                && Config.capsule(service);
    }

    private static void sync() {
        if (state == DONE && SystemClock.elapsedRealtime() >= doneUntil) {
            state = IDLE;
        }
        if (state == RETRYING && SystemClock.elapsedRealtime() >= retryUntil) {
            // the line has moved on behind the pill; what it saw last still stands
            state = RUNNING;
        }
        boolean allowed = canShow();
        // the full view is for reading, not for looking at over the app itself
        if (window != null && window.expOpen && MainActivity.isOnScreen()) window.closeExpanded();
        if (state == IDLE && !voiceOn) {
            // the full view may stay open on its own; the pill alone goes
            if (window != null && (!window.expOpen || !allowed)) removeWindow();
            else if (window != null) window.refreshExpanded();
            return;
        }
        if (window != null && !allowed) removeWindow();
        if (allowed) {
            if (window == null) tryAddWindow(TermService.get());
            if (window != null) window.refresh();
        }
    }

    private static void tryAddWindow(TermService service) {
        try {
            Context host = ScreenService.get() != null ? ScreenService.get() : service;
            boolean ofScreenControl = host instanceof ScreenService;
            if (!ofScreenControl && !Overlay.allowed(service)) return;
            int type = ofScreenControl ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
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
        window.destroy();
        window = null;
        Log.i("Termant", "capsule: hidden");
    }

    /** The screen agent temporarily lets gestures reach the app below the capsule. Main thread only. */
    static boolean isShown() { return window != null; }

    static void letThrough(boolean through) {
        CapsuleWindow w = window;
        if (w == null) return;
        try {
            if (through) w.params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            else w.params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            w.windows.updateViewLayout(w.pill, w.params);
            if (w.full != null && w.full.getLayoutParams() instanceof WindowManager.LayoutParams) {
                WindowManager.LayoutParams p = (WindowManager.LayoutParams) w.full.getLayoutParams();
                if (through) p.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                else p.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                w.windows.updateViewLayout(w.full, p);
            }
        } catch (Exception e) {
            Log.w("Termant", "capsule: could not change touch handling", e);
        }
    }

    /** Hide only while the screen agent takes an OCR picture; always restore in finally. */
    static void setSeen(boolean seen) {
        CapsuleWindow w = window;
        if (w == null) return;
        try {
            w.pill.setVisibility(seen ? View.VISIBLE : View.INVISIBLE);
            if (w.full != null) w.full.setVisibility(seen ? View.VISIBLE : View.INVISIBLE);
        } catch (Exception e) {
            Log.w("Termant", "capsule: could not change visibility", e);
        }
    }

    /** Opens Termant from the pill or its full view. */
    private static void openApp(Context host) {
        try {
            host.startActivity(new Intent(host, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        } catch (Exception e) {
            Log.e("Termant", "capsule: cannot open Termant", e);
        }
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
        /** The full view (three taps): the chat, Settings, the persona, the name. */
        LinearLayout full;
        boolean expOpen;
        private int taps;
        private long lastTap;
        private String shownChat = "\u0000";
        /** One tap waits this long, in case two more come and make it three. */
        private final Runnable openSoon = new Runnable() {
            @Override
            public void run() {
                taps = 0;
                openApp(context);
            }
        };

        CapsuleWindow(Context host, int type) {
            context = new android.view.ContextThemeWrapper(Lang.wrap(host), android.R.style.Theme_DeviceDefault);
            windows = (WindowManager) host.getSystemService(Context.WINDOW_SERVICE);
            px = host.getResources().getDisplayMetrics().density;
            params = new WindowManager.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(36 * px), type,
                    // touchable now: one tap brings Termant back, three open the pill fully
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            params.y = 0;
            params.setTitle("Termant capsule");

            pill = new LinearLayout(context);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable back = new GradientDrawable();
            back.setColor(BLACK);
            back.setCornerRadius(18 * px);
            pill.setBackground(back);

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
            // one tap: the app comes back; three taps: the pill opens fully
            pill.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    long now = SystemClock.uptimeMillis();
                    if (now - lastTap > 700) taps = 0;
                    lastTap = now;
                    taps++;
                    main.removeCallbacks(openSoon);
                    if (taps >= 3) {
                        taps = 0;
                        toggleExpanded();
                    } else {
                        main.postDelayed(openSoon, 750);
                    }
                }
            });
            Log.i("Termant", "capsule: shown");
        }

        // ------------------------------------------------------------ the full view

        /** Three taps: the half becomes whole — chat, Settings, persona, name. */
        void toggleExpanded() {
            if (expOpen) {
                closeExpanded();
                sync();
            } else {
                openExpanded();
            }
        }

        void closeExpanded() {
            if (!expOpen || full == null) return;
            expOpen = false;
            try {
                windows.removeView(full);
            } catch (Exception e) {
                // it went away with the window that owned it
            }
            full = null;
        }

        /** The pill goes with the service; the full view goes with the pill. */
        void destroy() {
            closeExpanded();
            try {
                windows.removeView(pill);
            } catch (Exception e) {
                // the window went away with the service that owned it
            }
        }

        private void openExpanded() {
            if (expOpen) return;
            shownChat = "\u0000";
            expOpen = true;
            full = new LinearLayout(context);
            full.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable back = new GradientDrawable();
            back.setColor(0xB807090C); // translucent reply below the capsule
            back.setCornerRadius(16 * px);
            back.setStroke(Math.max(1, Math.round(px)), (Theme.accent() & 0x00FFFFFF) | 0x59000000); // 1 dp, like the card's
            full.setBackground(back);
            full.setElevation(10 * px);
            int pad = (int) (14 * px);
            full.setPadding(pad, (int) (10 * px), pad, (int) (12 * px));

            // head: the app's name, then who the agent is being and who it is for
            LinearLayout head = new LinearLayout(context);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView title = new TextView(context);
            title.setText(context.getString(R.string.app_name));
            title.setTextColor(0xFFFFFFFF);
            title.setTextSize(14);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView who = new TextView(context);
            who.setTextColor(Theme.muted());
            who.setTextSize(12);
            who.setSingleLine(true);
            who.setEllipsize(android.text.TextUtils.TruncateAt.END);
            who.setMaxWidth((int) (150 * px));
            head.addView(who, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            gap(head, 6);
            android.widget.ImageView close = Ui.image(context, R.drawable.ic_close, Theme.muted());
            close.setPadding((int) (8 * px), (int) (6 * px), (int) (8 * px), (int) (6 * px));
            close.setContentDescription(context.getString(R.string.ask_close));
            close.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    closeExpanded();
                    sync();
                }
            });
            head.addView(close, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            full.addView(head, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            // the chat as it stands: the last words, each in one line
            TextView chat = new TextView(context);
            chat.setTextColor(Theme.text());
            chat.setTextSize(13);
            chat.setMaxLines(10);
            chat.setEllipsize(android.text.TextUtils.TruncateAt.END);
            chat.setPadding(0, (int) (8 * px), 0, (int) (10 * px));
            chat.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openApp(context); // all of it, and the box to answer, are in Termant
                }
            });
            full.addView(chat, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            // the two doors: the chat's own screen, and the settings behind it
            LinearLayout doors = new LinearLayout(context);
            doors.setGravity(Gravity.CENTER_VERTICAL);
            doors.addView(door(context.getString(R.string.full_chat), new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openApp(context);
                }
            }));
            gap(doors, 8);
            doors.addView(door(context.getString(R.string.settings), new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    closeExpanded();
                    MainActivity.openSettings(context);
                }
            }));
            full.addView(doors, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            // A compact check never executes a truncated command: review the full command first.
            LinearLayout review = new LinearLayout(context);
            review.setOrientation(LinearLayout.VERTICAL);
            TextView warning = new TextView(context);
            warning.setText(R.string.capsule_review);
            warning.setTextColor(0xffffffff);
            warning.setTypeface(Typeface.DEFAULT_BOLD);
            review.addView(warning);
            android.widget.ScrollView commandScroll = new android.widget.ScrollView(context);
            TextView command = new TextView(context);
            command.setTextColor(0xffffffff);
            command.setTextSize(13);
            command.setTypeface(Typeface.MONOSPACE);
            command.setPadding(0, (int) (6 * px), 0, (int) (6 * px));
            commandScroll.addView(command);
            review.addView(commandScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.round(100 * px)));
            LinearLayout choices = new LinearLayout(context);
            choices.addView(door(context.getString(R.string.approve_deny), new View.OnClickListener() {
                @Override public void onClick(View v) { approve(false); closeExpanded(); }
            }));
            gap(choices, 8);
            choices.addView(door(context.getString(R.string.approve_allow), new View.OnClickListener() {
                @Override public void onClick(View v) { approve(true); closeExpanded(); }
            }));
            review.addView(choices);
            full.addView(review);

            WindowManager.LayoutParams exp = new WindowManager.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, params.type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            exp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            exp.y = Math.round(44 * px); // right under the pill, which stands 36 high
            exp.setTitle("Termant capsule full");
            int screen = context.getResources().getDisplayMetrics().widthPixels;
            exp.width = Math.min(screen - Math.round(16 * px), Math.round(360 * px));
            try {
                windows.addView(full, exp);
            } catch (Exception e) {
                Log.e("Termant", "capsule: the full view cannot be shown", e);
                expOpen = false;
                full = null;
                return;
            }
            refreshExpanded();
            Log.i("Termant", "capsule: full view opened");
        }

        /** A small button in the full view's footer. */
        private TextView door(String text, View.OnClickListener click) {
            TextView b = new TextView(context);
            b.setText(text);
            b.setTextColor(Theme.accent());
            b.setTextSize(13);
            b.setGravity(Gravity.CENTER);
            b.setMinHeight(Math.round(36 * px));
            b.setPadding((int) (14 * px), (int) (6 * px), (int) (14 * px), (int) (6 * px));
            GradientDrawable back = new GradientDrawable();
            back.setColor(0x33FFFFFF);
            back.setCornerRadius(12 * px);
            b.setBackground(back);
            b.setOnClickListener(click);
            return b;
        }

        /** The words of the full view: the chat since it changed, who the agent is, who it is for. */
        void refreshExpanded() {
            if (!expOpen || full == null) return;
            try {
                TextView who = (TextView) ((LinearLayout) full.getChildAt(0)).getChildAt(1);
                StringBuilder label = new StringBuilder();
                TermService service = TermService.get();
                if (service != null) {
                    label.append(context.getString(Chat.personaLabelRes(Config.persona(context), true)));
                    String name = Config.userName(context);
                    if (!name.isEmpty()) label.append(" \u00b7 ").append(name);
                }
                who.setText(label.toString());

                LinearLayout review = (LinearLayout) full.getChildAt(3);
                boolean approving = state == APPROVAL;
                review.setVisibility(approving ? View.VISIBLE : View.GONE);
                full.getChildAt(1).setVisibility(approving ? View.GONE : View.VISIBLE);
                full.getChildAt(2).setVisibility(approving ? View.GONE : View.VISIBLE);
                if (approving) {
                    android.widget.ScrollView commandScroll = (android.widget.ScrollView) review.getChildAt(1);
                    ((TextView) commandScroll.getChildAt(0)).setText(approvalCommand);
                }
                String chat = chatText();
                if (!chat.equals(shownChat)) {
                    shownChat = chat;
                    TextView box = (TextView) full.getChildAt(1);
                    box.setText(chat.isEmpty() ? context.getString(R.string.full_empty) : chat);
                }
            } catch (Exception e) {
                // a shape it does not know: the next tick tries again
            }
        }

        /** The chat's last words, each message on its own line. */
        private String chatText() {
            TermService service = TermService.get();
            if (service == null || service.chat == null) return "";
            List<Chat.Message> all = service.chat.messages();
            StringBuilder out = new StringBuilder();
            int from = Math.max(0, all.size() - 8);
            for (int i = from; i < all.size(); i++) {
                Chat.Message m = all.get(i);
                String t = m.text == null ? "" : m.text.trim().replaceAll("\\s+", " ");
                if (t.isEmpty()) continue;
                if (t.length() > 140) t = t.substring(0, 139) + "\u2026";
                if (out.length() > 0) out.append("\n\n");
                // the label first, then ": " of the code's own — aapt trims a string's tail
                out.append(m.user ? context.getString(R.string.full_you)
                        : context.getString(R.string.app_name)).append(": ").append(t);
            }
            return out.toString();
        }

        void refresh() {
            if (expOpen) refreshExpanded(); // the chat below may have new words any moment
            int shownState = state == IDLE && voiceOn ? LISTENING : state;
            String display = words;
            if (voiceOn && !voiceWords.isEmpty() && state != APPROVAL && state != RETRYING) {
                display = voiceWords;
                if (state == IDLE || state == DONE) shownState = LISTENING;
            } else if (shownState == LISTENING) {
                display = context.getString(R.string.voice_listening);
            } else if (shownState == RUNNING) {
                TermService service = TermService.get();
                Conversation task = service == null || service.chat == null ? null
                        : service.chat.liveConversation(runningChat);
                if (task != null && task.isBusy()) {
                    String[] titles = context.getResources().getStringArray(R.array.activity_titles);
                    int activity = Math.max(0, Math.min(task.activity, titles.length - 1));
                    String detail = task.activityOutput.isEmpty() ? task.activityDetail : task.activityOutput;
                    display = detail.isEmpty() ? titles[activity] : titles[activity] + ": " + detail;
                }
            }
            int seconds = shownState == RETRYING
                    ? (int) Math.ceil(Math.max(0, retryUntil - SystemClock.elapsedRealtime()) / 1000f)
                    : -1;
            if (shown == shownState && shownWords.equals(display) && shownSeconds == seconds) return;
            shown = shownState;
            shownWords = display;
            shownSeconds = seconds;
            left.removeAllViews();
            right.removeAllViews();
            if (shownState == RETRYING) {
                add(left, label(String.valueOf(seconds), WHITE, true), 0);
                add(right, round(R.drawable.ic_stop, PURPLE, context.getString(R.string.chat_stop),
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                Capsule.stop();
                            }
                        }), 26);
            } else if (shownState == RUNNING) {
                add(left, icon(R.drawable.ic_terminal, WHITE), 16);
                if (!display.isEmpty()) {
                    gap(left, 7);
                    add(left, label(display, WHITE, false, 150), 0);
                }
                add(right, round(R.drawable.ic_stop, 0xFF2A2A2A, context.getString(R.string.chat_stop),
                        new View.OnClickListener() {
                            @Override public void onClick(View v) { Capsule.stop(); }
                        }), 26);
            } else if (shownState == APPROVAL) {
                View dot = new View(context);
                GradientDrawable d = new GradientDrawable();
                d.setColor(ORANGE);
                d.setCornerRadius(4 * px);
                dot.setBackground(d);
                left.addView(dot, new LinearLayout.LayoutParams((int) (8 * px), (int) (8 * px)));
                gap(left, 7);
                add(left, label(display, WHITE, true), 0);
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
                                openExpanded();
                            }
                        }), 26);
            } else if (shownState == LISTENING) {
                add(left, icon(R.drawable.ic_mic, WHITE), 16);
                gap(left, 7);
                add(left, label(display, WHITE, false, 150), 0);
                add(right, round(R.drawable.ic_stop, 0xFF2A2A2A, context.getString(R.string.voice_stop),
                        new View.OnClickListener() { @Override public void onClick(View v) {
                            TermService service = TermService.get();
                            if (service != null) service.stopOfflineScreen();
                        }}), 26);
            } else if (shownState == DONE) {
                add(left, icon(R.drawable.ic_check, GREEN), 17);
                gap(left, 7);
                add(left, label(display, WHITE, false), 0);
            }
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
            return label(text, color, bold, 96);
        }

        private TextView label(String text, int color, boolean bold, int maxDp) {
            TextView t = new TextView(context);
            t.setText(text);
            t.setTextColor(color);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            t.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setMaxWidth((int) (maxDp * px)); // the pill stays a pill, even for a long command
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
