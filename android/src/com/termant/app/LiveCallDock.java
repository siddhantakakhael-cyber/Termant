package com.termant.app;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;

/** Bottom-only call controls for the existing call; never owns a second microphone or call. */
final class LiveCallDock {
    interface Actions { void open(); void mute(); void end(); void persona(String id); }
    private final Context context;
    private final WindowManager manager;
    private final LinearLayout view;
    private final LinearLayout controls;
    private final WindowManager.LayoutParams params;
    private LinearLayout approvalView, personaPicker;
    private TextView avatar, personaLabel;
    private Ask.Question approval;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TextView timer;
    private final TextView caption;
    private final ImageView stopTask;
    private String statusChatId = "", statusLabel = "";
    private static volatile LiveCallDock shown;
    private boolean closed, captureHidden, screenOff;
    private final android.content.BroadcastReceiver screenState = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c, android.content.Intent intent) {
            screenOff = android.content.Intent.ACTION_SCREEN_OFF.equals(intent.getAction());
            if (screenOff) {
                caption.setText("");
                caption.setVisibility(View.GONE);
                clearApproval();
                clearPersonaPicker();
            }
            applyVisibility();
            TermService.pokeSurfaces();
        }
    };
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (closed) return;
            updateTimer();
            main.postDelayed(this, 1000);
        }
    };

    private void updateTimer() {
        long seconds = CallActivity.callElapsedMillis() / 1000;
        timer.setText(String.format(Locale.US, "%02d:%02d  ·  %s", seconds / 60, seconds % 60,
                statusLabel.isEmpty() ? "Live" : statusLabel));
    }

    static LiveCallDock show(Context app, Actions actions) {
        Context host = ScreenService.get() != null ? ScreenService.get() : app;
        if (!(host instanceof ScreenService) && !Overlay.allowed(host)) return null;
        try {
            if (shown != null) shown.hide();
            shown = new LiveCallDock(host, actions);
            TermService.pokeSurfaces();
            return shown;
        }
        catch (Exception e) { android.util.Log.w("Termant", "live call dock unavailable", e); return null; }
    }

    private LiveCallDock(Context context, Actions actions) {
        this.context = context;
        manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        int type = context instanceof ScreenService ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                : Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        params = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64), type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_SECURE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        params.x = 0; params.y = dp(12); params.horizontalMargin = .035f;
        params.setTitle("Termant live call controls");
        view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable(); bg.setColor(0xe61f2c34);
        bg.setCornerRadius(dp(32)); bg.setStroke(dp(1), 0x9900a884); view.setBackground(bg);

        controls = new LinearLayout(context);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setPadding(dp(12), 0, dp(12), 0);
        view.addView(controls, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));

        String name = Config.personaName(context, Config.persona(context));
        avatar = new TextView(context);
        avatar.setText(name.isEmpty() ? "T" : name.substring(0, 1)); avatar.setTextColor(0xffe9edef);
        avatar.setTextSize(16); avatar.setTypeface(Typeface.DEFAULT_BOLD); avatar.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable(); circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0xff005c4b); avatar.setBackground(circle);
        avatar.setContentDescription(context.getString(R.string.call_persona_change));
        avatar.setOnClickListener(v -> showPersonaPicker(actions));
        controls.addView(avatar, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout title = new LinearLayout(context); title.setOrientation(LinearLayout.VERTICAL);
        title.setPadding(dp(9), 0, 0, 0); title.setContentDescription("Open live call");
        personaLabel = new TextView(context); personaLabel.setText(name); personaLabel.setSingleLine(true);
        personaLabel.setEllipsize(android.text.TextUtils.TruncateAt.END); personaLabel.setTextColor(0xffe9edef);
        personaLabel.setTextSize(14); personaLabel.setTypeface(Typeface.DEFAULT_BOLD); title.addView(personaLabel);
        timer = new TextView(context); timer.setTextColor(0xffa6d5c9); timer.setTextSize(11);
        timer.setSingleLine(true); timer.setEllipsize(android.text.TextUtils.TruncateAt.END); title.addView(timer);
        caption = new TextView(context); caption.setTextColor(0xffe9edef); caption.setTextSize(11);
        caption.setSingleLine(true); caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
        caption.setVisibility(View.GONE); title.addView(caption);
        title.setOnClickListener(v -> actions.open());
        controls.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        stopTask = button(R.drawable.ic_stop, context.getString(R.string.task_stop), 0xff31434b, v -> {
            TermService service = TermService.get();
            if (service != null && !statusChatId.isEmpty()) service.chat.stopTask(statusChatId);
        });
        stopTask.setVisibility(View.GONE);
        button(R.drawable.ic_mic, "Mute or unmute", 0xff31434b, v -> actions.mute());
        button(R.drawable.ic_call, context.getString(R.string.call_end), 0xffc5343c, v -> actions.end());
        manager.addView(view, params);
        android.content.IntentFilter screenFilter = new android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF);
        screenFilter.addAction(android.content.Intent.ACTION_USER_PRESENT);
        try {
            context.registerReceiver(screenState, screenFilter);
        } catch (RuntimeException e) {
            manager.removeView(view);
            throw e;
        }
        applyVisibility();
        tick.run();
    }
    private ImageView button(int icon, String label, int color, View.OnClickListener onClick) {
        ImageView image = Ui.iconButton(context, icon, label, 0xffffffff, 42, 20);
        GradientDrawable bg = new GradientDrawable(); bg.setColor(color); bg.setShape(GradientDrawable.OVAL);
        image.setBackground(bg); image.setOnClickListener(onClick);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(42), dp(42)); size.leftMargin = dp(6);
        controls.addView(image, size);
        return image;
    }
    /** Use this same window for a private screen-action approval when a call is docked. */
    static boolean syncApproval(Ask.Question question) {
        LiveCallDock dock = shown;
        if (dock == null || dock.closed) return false;
        android.app.KeyguardManager lock = (android.app.KeyguardManager) dock.context.getSystemService(Context.KEYGUARD_SERVICE);
        if (question == null || !question.privateApproval || question.choices.size() != 2
                || MainActivity.isOnScreen() || dock.screenOff || lock == null || lock.isKeyguardLocked()) {
            dock.clearApproval();
            return false;
        }
        if (dock.approval == question) return true;
        dock.clearPersonaPicker();
        dock.clearApproval();
        try {
            dock.approval = question;
            dock.approvalView = new LinearLayout(dock.context);
            dock.approvalView.setOrientation(LinearLayout.VERTICAL);
            dock.approvalView.setPadding(dock.dp(16), dock.dp(8), dock.dp(16), 0);
            TextView request = new TextView(dock.context);
            request.setText(question.text);
            request.setTextSize(14);
            request.setTextColor(0xffffffff);
            android.widget.ScrollView review = new android.widget.ScrollView(dock.context);
            review.setFillViewport(false);
            review.setVerticalScrollBarEnabled(true);
            review.addView(request);
            dock.approvalView.addView(review, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            TextView hint = new TextView(dock.context);
            hint.setText(R.string.ask_review_scroll);
            hint.setTextColor(0xffa6d5c9); hint.setTextSize(11);
            dock.approvalView.addView(hint);
            LinearLayout choices = new LinearLayout(dock.context);
            for (final String choice : question.choices) {
                android.widget.Button button = new android.widget.Button(dock.context);
                button.setText(choice); button.setAllCaps(false);
                button.setOnClickListener(v -> {
                    // A stale window must never answer a newer approval.
                    if (Ask.pending() != question || dock.approval != question) return;
                    Ask.answer(question, choice);
                });
                choices.addView(button, new LinearLayout.LayoutParams(0, dock.dp(48), 1));
            }
            dock.approvalView.addView(choices);
            int available = dock.context.getResources().getDisplayMetrics().heightPixels;
            int reviewHeight = Math.max(dock.dp(120), Math.min(dock.dp(190), available / 3));
            dock.view.addView(dock.approvalView, 0, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, reviewHeight));
            dock.params.height = dock.dp(64) + reviewHeight;
            dock.manager.updateViewLayout(dock.view, dock.params);
            return true;
        } catch (Exception e) {
            android.util.Log.w("Termant", "live approval unavailable", e);
            dock.clearApproval();
            return false; // notification and the existing approval overlay remain available
        }
    }

    private void clearApproval() {
        approval = null;
        if (approvalView == null) return;
        view.removeView(approvalView);
        approvalView = null;
        params.height = dp(64);
        try { manager.updateViewLayout(view, params); } catch (Exception ignored) { }
    }

    void setPersona(String id) {
        if (closed) return;
        String name = Config.personaName(context, id);
        personaLabel.setText(name);
        avatar.setText(name.isEmpty() ? "T" : name.substring(0, 1));
    }

    private void showPersonaPicker(Actions actions) {
        if (approval != null || Ask.pending() != null || closed) return;
        if (personaPicker != null) { clearPersonaPicker(); return; }
        personaPicker = new LinearLayout(context);
        personaPicker.setOrientation(LinearLayout.VERTICAL);
        personaPicker.setPadding(dp(12), dp(5), dp(12), 0);
        TextView note = new TextView(context);
        note.setText(R.string.call_persona_reset_note); note.setTextColor(0xffe9edef); note.setTextSize(11);
        personaPicker.addView(note);
        android.widget.HorizontalScrollView scroller = new android.widget.HorizontalScrollView(context);
        LinearLayout choices = new LinearLayout(context);
        for (final String id : new String[]{"", "ultron", "jarvis", "miss_minute", "friday"}) {
            android.widget.Button option = new android.widget.Button(context);
            option.setText(Chat.personaLabelRes(id, false)); option.setAllCaps(false);
            option.setOnClickListener(v -> {
                if (Ask.pending() != null || approval != null) { clearPersonaPicker(); return; }
                clearPersonaPicker();
                actions.persona(id);
            });
            choices.addView(option, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
        }
        for (CustomAgents.Agent agent : CustomAgents.list(context)) {
            android.widget.Button option = new android.widget.Button(context);
            option.setText(agent.name); option.setAllCaps(false);
            option.setOnClickListener(v -> {
                if (Ask.pending() != null || approval != null) { clearPersonaPicker(); return; }
                clearPersonaPicker(); actions.persona(agent.id);
            });
            choices.addView(option);
        }
        scroller.addView(choices);
        personaPicker.addView(scroller);
        view.addView(personaPicker, 0, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(85)));
        params.height = dp(149);
        try { manager.updateViewLayout(view, params); }
        catch (Exception e) { clearPersonaPicker(); }
    }

    private void clearPersonaPicker() {
        if (personaPicker == null) return;
        view.removeView(personaPicker);
        personaPicker = null;
        params.height = dp(64);
        try { manager.updateViewLayout(view, params); } catch (Exception ignored) { }
    }

    /** Show a human-readable task stage, not commands or raw output, in the call bar. */
    static void syncStatus(Chat chat) {
        LiveCallDock dock = shown;
        if (dock == null || dock.closed) return;
        boolean busy = chat != null && chat.isBusy() && !chat.quiet();
        dock.statusChatId = busy ? chat.id() : "";
        if (busy) {
            Context words = Lang.of(dock.context);
            String[] titles = words.getResources().getStringArray(R.array.activity_titles);
            int index = Math.max(0, Math.min(titles.length - 1, chat.activity()));
            dock.statusLabel = chat.status().isEmpty() ? titles[index] : words.getString(R.string.activity_setup);
        } else dock.statusLabel = "";
        dock.stopTask.setVisibility(busy ? View.VISIBLE : View.GONE);
        dock.updateTimer();
    }

    void caption(String who, String text) {
        if (closed) return;
        android.app.KeyguardManager lock = (android.app.KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        if (screenOff || lock == null || lock.isKeyguardLocked()) {
            caption.setText(""); caption.setVisibility(View.GONE); return;
        }
        String prefix = "me".equals(who) ? "You: " : "";
        caption.setText(prefix + text);
        caption.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }
    static boolean isShown() { return shown != null && !shown.closed; }
    private void applyVisibility() {
        android.app.KeyguardManager lock = (android.app.KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        boolean locked = lock == null || lock.isKeyguardLocked();
        view.setVisibility(captureHidden || screenOff || locked ? View.INVISIBLE : View.VISIBLE);
    }
    static void setSeen(boolean seen) {
        if (!isShown()) return;
        shown.captureHidden = !seen;
        shown.applyVisibility();
    }
    static void letThrough(boolean through) {
        if (!isShown()) return;
        // Disabling the view is insufficient: the window would still receive the gesture.
        try {
            WindowManager.LayoutParams p = (WindowManager.LayoutParams) shown.view.getLayoutParams();
            if (through) p.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            else p.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            shown.manager.updateViewLayout(shown.view, p);
        } catch (Exception ignored) { }
    }
    private int dp(float value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }
    void hide() {
        if (closed) return;
        closed = true; main.removeCallbacks(tick);
        if (shown == this) shown = null;
        try { context.unregisterReceiver(screenState); } catch (Exception ignored) { }
        try { manager.removeView(view); } catch (Exception ignored) { }
        TermService.pokeSurfaces(); // restore the normal approval fallback if one was waiting
    }
}
