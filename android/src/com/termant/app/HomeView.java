package com.termant.app;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/** Navigation over existing chats and tasks; it never owns or replaces their data. */
final class HomeView extends LinearLayout {
    interface Host {
        void openPersona(String persona);
        void openConversation(String id);
        void openSettings();
        void openHistory();
        void openTerminal();
        void showQuestion();
    }

    private static final String[] IDS = {"", "ultron", "jarvis", "miss_minute", "friday"};
    private static final String[] NAMES = {"Termant", "Ultron", "Jarvis", "Miss Minute", "Friday"};
    private static final String[] STYLES = {"Assistant", "Dramatic", "Composed", "Cheerful", "Friendly"};
    private static final int[] RINGS = {0xffaa8740, 0xff7c858c, 0xff788e9f, 0xffc28d4e, 0xff71977e};
    private static final int[] TINTS = {0xffeee7d7, 0xffe7e9e9, 0xffe4eaf0, 0xfff5eadb, 0xffe5efe6};
    private final Host host;
    private final LinearLayout body, footer;
    private final EditText search;
    private final TextView callBanner;
    private final Handler handler = new Handler(android.os.Looper.getMainLooper());
    private Chat chat;
    private int tab;
    private java.util.List<Chat.TaskSummary> savedTasks = java.util.Collections.emptyList();
    private long savedTasksRead;
    private final Runnable refreshClock = new Runnable() {
        @Override public void run() {
            if (!isAttachedToWindow()) return;
            if (isShown()) {
                updateCallBanner();
                if (tab == 1 || tab == 2) render();
            }
            handler.postDelayed(this, 2000);
        }
    };

    HomeView(Context c, Host host) {
        super(c);
        this.host = host;
        setOrientation(VERTICAL);
        setBackgroundColor(Theme.isLight() ? 0xffffffff : Theme.bg());

        LinearLayout header = new LinearLayout(c);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(12), dp(10), dp(6));
        TextView title = text("Termant", 23, Theme.text());
        title.setTypeface(Ui.medium());
        header.addView(title, new LayoutParams(0, dp(44), 1));
        ImageView find = Ui.iconButton(c, R.drawable.ic_search, "Search chats", Theme.text(), 40, 21);
        header.addView(find, new LayoutParams(dp(40), dp(40)));
        ImageView more = Ui.iconButton(c, R.drawable.ic_more, "More options", Theme.text(), 40, 21);
        more.setOnClickListener(v -> {
            PopupMenu menu = new PopupMenu(c, v);
            menu.getMenu().add("Chat history").setOnMenuItemClickListener(item -> { host.openHistory(); return true; });
            menu.getMenu().add("Ubuntu terminal").setOnMenuItemClickListener(item -> { host.openTerminal(); return true; });
            menu.getMenu().add("Settings").setOnMenuItemClickListener(item -> { host.openSettings(); return true; });
            menu.show();
        });
        header.addView(more, new LayoutParams(dp(40), dp(40)));
        addView(header);

        callBanner = text("Call in progress", 13, 0xffffffff);
        callBanner.setGravity(Gravity.CENTER);
        callBanner.setTypeface(Ui.medium());
        callBanner.setBackgroundColor(0xff216d50);
        callBanner.setContentDescription("Return to call");
        callBanner.setOnClickListener(v -> CallActivity.returnToCall(c));
        addView(callBanner, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(32)));
        callBanner.setVisibility(GONE);

        search = new EditText(c);
        search.setSingleLine(true);
        search.setTextSize(15);
        search.setTextColor(Theme.text());
        search.setHintTextColor(Theme.muted());
        search.setHint("Search chats");
        search.setContentDescription("Search personas");
        find.setOnClickListener(v -> { showTab(0); search.requestFocus();
            android.view.inputmethod.InputMethodManager keyboard = (android.view.inputmethod.InputMethodManager)
                    c.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.showSoftInput(search, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        });

        search.setPadding(dp(16), 0, dp(16), 0);
        search.setBackground(Ui.rounded(c, Theme.isLight() ? 0xfff1f3f0 : Theme.surfaceHigh(), 24));
        LayoutParams searchSize = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        searchSize.setMargins(dp(16), dp(4), dp(16), dp(8));
        addView(search, searchSize);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { if (tab == 0) render(); }
            @Override public void afterTextChanged(Editable e) { }
        });

        body = new LinearLayout(c);
        body.setOrientation(VERTICAL);
        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        scroll.addView(body);
        addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        footer = new LinearLayout(c);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(dp(5), dp(4), dp(5), dp(5));
        addView(footer, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(65)));
        renderFooter();
    }

    void bind(Chat chat) { this.chat = chat; savedTasksRead = 0; refresh(); }
    void refresh() { updateCallBanner(); render(); renderFooter(); }
    private int dp(float x) { return Ui.dp(getContext(), x); }
    private TextView text(String value, float size, int color) {
        TextView view = new TextView(getContext());
        view.setText(value); view.setTextSize(size); view.setTextColor(color);
        return view;
    }
    private void updateCallBanner() {
        boolean live = CallActivity.isCallLive();
        callBanner.setVisibility(live ? VISIBLE : GONE);
        if (live) {
            long seconds = CallActivity.callElapsedMillis() / 1000;
            callBanner.setText(String.format(Locale.US, "Call in progress  ·  %02d:%02d   ›", seconds / 60, seconds % 60));
        }
    }
    private void showTab(int which) {
        if (which == 3) { host.openSettings(); return; }
        tab = which;
        savedTasksRead = 0;
        search.setVisibility(tab == 0 ? VISIBLE : GONE);
        render(); renderFooter();
    }
    private void renderFooter() {
        footer.removeAllViews();
        String[] labels = {"Chats", "Tasks", "Approvals", "Settings"};
        int[] icons = {R.drawable.ic_chat, R.drawable.ic_list, R.drawable.ic_check, R.drawable.ic_settings};
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            int color = tab == i ? (Theme.isLight() ? 0xff1e694d : 0xffd6bc79) : Theme.muted();
            LinearLayout button = new LinearLayout(getContext());
            button.setOrientation(VERTICAL); button.setGravity(Gravity.CENTER);
            button.setContentDescription(labels[i]);
            button.addView(Ui.image(getContext(), icons[i], color), new LayoutParams(dp(21), dp(21)));
            TextView name = text(labels[i], 11, color); name.setGravity(Gravity.CENTER);
            LayoutParams labelSize = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            labelSize.topMargin = dp(3); button.addView(name, labelSize);
            button.setOnClickListener(v -> showTab(index));
            footer.addView(button, new LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        }
    }
    private void render() {
        if (body == null) return;
        body.removeAllViews();
        if (tab == 0) renderChats(); else if (tab == 1) renderTasks(); else renderApprovals();
    }
    private void renderChats() {
        String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        int shown = 0;
        for (int i = 0; i < IDS.length; i++) {
            final String id = IDS[i];
            Chat.Summary summary = chat == null ? null : chat.personaSummary(id);
            String preview = summary == null || summary.title.isEmpty() ? "Start a conversation" : summary.title.replace('\n', ' ');
            if (!query.isEmpty() && !NAMES[i].toLowerCase(Locale.ROOT).contains(query)
                    && !preview.toLowerCase(Locale.ROOT).contains(query)) continue;
            shown++;
            LinearLayout row = new LinearLayout(getContext());
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(10), dp(16), dp(10));
            row.setBackground(Ui.pressable(getContext(), 0x00000000, 0));
            row.setContentDescription("Open " + NAMES[i] + " chat");
            row.addView(avatar(i), new LayoutParams(dp(52), dp(52)));
            LinearLayout copy = new LinearLayout(getContext()); copy.setOrientation(VERTICAL);
            LayoutParams copySize = new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            copySize.leftMargin = dp(12);
            LinearLayout top = new LinearLayout(getContext()); top.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = text(NAMES[i], 16, Theme.text()); name.setTypeface(Ui.medium()); name.setSingleLine(true);
            top.addView(name, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (summary != null && summary.updated > 0) {
                CharSequence when = DateUtils.getRelativeTimeSpanString(summary.updated, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS);
                top.addView(text(when.toString(), 11, Theme.muted()));
            }
            copy.addView(top);
            TextView style = text(STYLES[i], 11, RINGS[i]); style.setPadding(0, dp(2), 0, dp(2)); copy.addView(style);
            TextView last = text(preview, 13, Theme.muted()); last.setSingleLine(true);
            last.setEllipsize(android.text.TextUtils.TruncateAt.END); copy.addView(last);
            row.addView(copy, copySize);
            row.setOnClickListener(v -> {
                if (chat == null) { Toast.makeText(getContext(), "Preparing chat", Toast.LENGTH_SHORT).show(); return; }
                host.openPersona(id);
            });
            body.addView(row);
        }
        if (shown == 0) empty("No matching chats");
    }
    private View avatar(int i) {
        FrameLayout frame = new FrameLayout(getContext());
        GradientDrawable circle = new GradientDrawable(); circle.setShape(GradientDrawable.OVAL);
        circle.setColor(Theme.isLight() ? TINTS[i] : 0xff292c28); circle.setStroke(dp(2), RINGS[i]);
        frame.setBackground(circle);
        TextView initial = text(i == 3 ? "M" : NAMES[i].substring(0, 1), 21, Theme.isLight() ? 0xff353d38 : 0xfff5f2e9);
        initial.setTypeface(Typeface.DEFAULT_BOLD); initial.setGravity(Gravity.CENTER);
        frame.addView(initial, new FrameLayout.LayoutParams(-1, -1));
        return frame;
    }
    private java.util.List<Chat.TaskSummary> savedTasks() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (chat != null && (savedTasksRead == 0 || now - savedTasksRead >= 10000)) {
            savedTasks = chat.taskHistory(); savedTasksRead = now;
        }
        return savedTasks;
    }
    private void renderTasks() {
        heading("Tasks");
        if (chat == null) { empty("Preparing tasks…"); return; }
        java.util.List<Conversation> active = chat.activeTasks();
        java.util.List<Chat.TaskSummary> saved = savedTasks();
        if (active.isEmpty() && saved.isEmpty()) { empty("No recorded tasks yet."); return; }
        for (Conversation c : active) {
            LinearLayout card = card();
            TextView title = text(c.title().isEmpty() ? "Task" : c.title(), 16, Theme.text());
            title.setTypeface(Ui.medium()); card.addView(title);
            TextView status = text(c.status == null || c.status.isEmpty() ? "Running" : c.status, 13, Theme.muted());
            status.setPadding(0, dp(6), 0, dp(4)); card.addView(status);
            ProgressBar progress = new ProgressBar(getContext(), null, android.R.attr.progressBarStyleHorizontal);
            progress.setIndeterminate(true); card.addView(progress, new LayoutParams(-1, dp(5)));
            Chat.Message last = c.lastMessage();
            if (last != null) for (String step : last.steps) {
                TextView line = text("•  " + step, 13, Theme.muted()); line.setPadding(0, dp(5), 0, 0); card.addView(line);
            }
            card.setOnClickListener(v -> host.openConversation(c.id()));
            addCard(card);
        }
        if (!saved.isEmpty()) {
            TextView subtitle = text("RECORDED ACTIVITY", 11, Theme.muted());
            subtitle.setTypeface(Ui.medium()); subtitle.setPadding(dp(18), dp(18), dp(18), dp(4)); body.addView(subtitle);
        }
        for (Chat.TaskSummary task : saved) {
            LinearLayout card = card();
            TextView title = text(task.title, 15, Theme.text()); title.setTypeface(Ui.medium());
            title.setMaxLines(2); title.setEllipsize(android.text.TextUtils.TruncateAt.END); card.addView(title);
            TextView status = text(task.state, 12, Theme.muted()); status.setPadding(0, dp(5), 0, 0); card.addView(status);
            for (String step : task.steps) {
                TextView line = text("•  " + step, 12, Theme.muted()); line.setMaxLines(2);
                line.setEllipsize(android.text.TextUtils.TruncateAt.END); line.setPadding(0, dp(4), 0, 0); card.addView(line);
            }
            if (!task.result.isEmpty()) {
                TextView result = text(task.result, 13, Theme.text()); result.setMaxLines(3);
                result.setEllipsize(android.text.TextUtils.TruncateAt.END); result.setPadding(0, dp(8), 0, 0); card.addView(result);
            }
            card.setContentDescription("Open recorded activity: " + task.title);
            card.setOnClickListener(v -> host.openConversation(task.chatId)); addCard(card);
        }
    }
    private void renderApprovals() {
        heading("Approvals");
        Ask.Question q = Ask.pending();
        android.app.KeyguardManager lock = (android.app.KeyguardManager) getContext().getSystemService(Context.KEYGUARD_SERVICE);
        boolean locked = lock == null || lock.isKeyguardLocked();
        if (locked) { empty("Unlock the phone to review requests."); return; }
        boolean found = false;
        if (q != null) {
            LinearLayout card = card();
            TextView title = text("Waiting for your answer", 15, Theme.text()); title.setTypeface(Ui.medium()); card.addView(title);
            TextView message = text(q.text, 14, Theme.text()); message.setPadding(0, dp(8), 0, dp(8)); card.addView(message);
            TextView action = text("Review and answer  ›", 14, Theme.accent()); card.addView(action);
            card.setContentDescription("Review pending approval");
            card.setOnClickListener(v -> host.showQuestion()); addCard(card); found = true;
        }
        for (Chat.TaskSummary task : savedTasks()) {
            if (!task.awaitingApproval) continue;
            LinearLayout card = card();
            TextView title = text("Command approval in chat", 15, Theme.text()); title.setTypeface(Ui.medium()); card.addView(title);
            TextView message = text(task.title, 13, Theme.muted()); message.setMaxLines(2);
            message.setEllipsize(android.text.TextUtils.TruncateAt.END); message.setPadding(0, dp(8), 0, dp(8)); card.addView(message);
            card.addView(text("Open chat to review  ›", 14, Theme.accent()));
            card.setContentDescription("Review command approval: " + task.title);
            card.setOnClickListener(v -> host.openConversation(task.chatId)); addCard(card); found = true;
        }
        if (!found) empty("No question is waiting.");
    }
    private LinearLayout card() {
        LinearLayout card = new LinearLayout(getContext()); card.setOrientation(VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setBackground(Ui.rounded(getContext(), Theme.surfaceHigh(), 16));
        return card;
    }
    private void addCard(View card) {
        LayoutParams size = new LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT);
        size.setMargins(dp(16), dp(8), dp(16), dp(4)); body.addView(card, size);
    }
    private void heading(String value) {
        TextView h = text(value, 21, Theme.text()); h.setTypeface(Ui.medium());
        h.setPadding(dp(18), dp(14), dp(18), dp(8)); body.addView(h);
    }
    private void empty(String value) {
        TextView t = text(value, 14, Theme.muted()); t.setPadding(dp(18), dp(20), dp(18), 0); body.addView(t);
    }
    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); handler.post(refreshClock); }
    @Override protected void onDetachedFromWindow() { handler.removeCallbacks(refreshClock); super.onDetachedFromWindow(); }
}
