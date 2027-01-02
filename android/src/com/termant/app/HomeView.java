package com.termant.app;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.HapticFeedbackConstants;
import android.text.Editable;
import android.text.TextWatcher;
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
        void callPersona(String persona);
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
    private final LinearLayout body, footer, filters;
    private final FrameLayout footerFrame;
    private final View indicator;
    private final ScrollView scroll;
    private android.animation.ValueAnimator slide;
    private int filter;
    private float downX, downY;
    private boolean horizontalGesture, pullGesture;
    private String liveSignature = "";
    private final EditText search;
    private final TextView callBanner;
    private final TextView appTitle;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Chat chat;
    private final Runnable summariesUpdated = () -> { if (isAttachedToWindow() && this.tab == 0) render(); };
    private int tab;
    private final int[] tabOrder = {0, 1, 2, 3};
    private java.util.List<Chat.TaskSummary> savedTasks = java.util.Collections.emptyList();
    private long savedTasksRead;
    private boolean savedTasksLoading;
    private int tasksGeneration;
    private final Runnable refreshClock = new Runnable() {
        @Override public void run() {
            if (!isAttachedToWindow()) return;
            if (isShown()) {
                updateCallBanner();
                if (tab == 1 || tab == 2) render();
                else if (tab == 0) {
                    String sig = taskSignature();
                    if (!sig.equals(liveSignature)) { liveSignature = sig; render(); }
                }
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
        appTitle = text(DynamicUi.load(c).optString("appTitle", "Termant"), 23, Theme.text());
        appTitle.setTypeface(Ui.medium());
        header.addView(appTitle, new LayoutParams(0, dp(44), 1));
        ImageView find = Ui.iconButton(c, R.drawable.ic_search, "Search chats", Theme.text(), 40, 21);
        header.addView(find, new LayoutParams(dp(40), dp(40)));
        ImageView add = Ui.iconButton(c, R.drawable.ic_plus, "Add agent", Theme.text(), 40, 21);
        add.setOnClickListener(v -> addAgentDialog());
        header.addView(add, new LayoutParams(dp(40), dp(40)));
        ImageView more = Ui.iconButton(c, R.drawable.ic_more, "More options", Theme.text(), 40, 21);
        more.setOnClickListener(v -> {
            PopupMenu menu = new PopupMenu(c, v);
            menu.getMenu().add("Add agent").setOnMenuItemClickListener(item -> { addAgentDialog(); return true; });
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
        find.setOnClickListener(v -> focusSearch());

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

        filters = new LinearLayout(c);
        filters.setOrientation(HORIZONTAL); filters.setPadding(dp(16), 0, dp(16), dp(8));
        addView(filters, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        renderFilters();

        body = new LinearLayout(c);
        body.setOrientation(VERTICAL);
        scroll = new ScrollView(c) {
            @Override public boolean onInterceptTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    downX = e.getX(); downY = e.getY(); horizontalGesture = pullGesture = false;
                } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    float dx = e.getX() - downX, dy = e.getY() - downY;
                    if (Math.abs(dx) > dp(36) && Math.abs(dx) > Math.abs(dy) * 1.4f) horizontalGesture = true;
                    else if (tab == 0 && getScrollY() == 0 && dy > dp(76) && dy > Math.abs(dx) * 1.5f) pullGesture = true;
                    if (horizontalGesture || pullGesture) return true;
                }
                return super.onInterceptTouchEvent(e);
            }
            @Override public boolean onTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_MOVE && !horizontalGesture && !pullGesture) {
                    float dx = e.getX() - downX, dy = e.getY() - downY;
                    if (Math.abs(dx) > dp(36) && Math.abs(dx) > Math.abs(dy) * 1.4f) horizontalGesture = true;
                    else if (tab == 0 && getScrollY() == 0 && dy > dp(76) && dy > Math.abs(dx) * 1.5f) pullGesture = true;
                }
                if (horizontalGesture || pullGesture) {
                    if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                        float dx = e.getX() - downX;
                        if (horizontalGesture && Math.abs(dx) > dp(72)) showTab(tabOrder[Math.max(0, Math.min(3, tabPosition(tab) + (dx < 0 ? 1 : -1)))]);
                        else if (pullGesture) HomeView.this.focusSearch();
                        horizontalGesture = pullGesture = false;
                    } else if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) horizontalGesture = pullGesture = false;
                    return true;
                }
                return super.onTouchEvent(e);
            }
        };
        scroll.setFillViewport(true);
        scroll.addView(body);
        addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        footerFrame = new FrameLayout(c);
        footer = new LinearLayout(c);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(dp(5), dp(4), dp(5), dp(5));
        footerFrame.addView(footer, new FrameLayout.LayoutParams(-1, -1));
        indicator = new View(c); indicator.setBackground(Ui.rounded(c, Theme.accent(), 999));
        FrameLayout.LayoutParams line = new FrameLayout.LayoutParams(dp(42), dp(3), Gravity.TOP | Gravity.LEFT);
        footerFrame.addView(indicator, line);
        footerFrame.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, oright, ob) -> {
            if (slide == null || !slide.isRunning()) indicator.setTranslationX(indicatorPosition(tab));
        });
        addView(footerFrame, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(65)));
        applyDynamicUi();
    }

    void bind(Chat chat) {
        if (this.chat != null && this.chat != chat) this.chat.setSummaryListener(null);
        this.chat = chat;
        tasksGeneration++; savedTasksLoading = false; savedTasks = java.util.Collections.emptyList();
        if (chat != null) chat.setSummaryListener(summariesUpdated);
        savedTasksRead = 0; savedTasks(); refresh();
    }
    void refresh() { updateCallBanner(); render(); renderFooter(); }

    void applyDynamicUi() {
        org.json.JSONObject config = DynamicUi.load(getContext());
        appTitle.setText(config.optString("appTitle", "Termant"));
        org.json.JSONArray order = config.optJSONArray("homeTabsOrder");
        String[] ids = {"chats", "tasks", "approvals", "settings"};
        for (int i = 0; i < tabOrder.length; i++) {
            tabOrder[i] = i;
            if (order != null) for (int j = 0; j < ids.length; j++)
                if (ids[j].equals(order.optString(i))) { tabOrder[i] = j; break; }
        }
        renderFooter();
        indicator.setTranslationX(indicatorPosition(tab));
    }
    private int tabPosition(int id) {
        for (int i = 0; i < tabOrder.length; i++) if (tabOrder[i] == id) return i;
        return 0;
    }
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
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        if (which == 3) { host.openSettings(); return; }
        tab = which;
        savedTasksRead = 0;
        search.setVisibility(tab == 0 ? VISIBLE : GONE);
        filters.setVisibility(tab == 0 ? VISIBLE : GONE);
        render(); renderFooter();
        if (slide != null) slide.cancel();
        slide = android.animation.ValueAnimator.ofFloat(indicator.getTranslationX(), indicatorPosition(tab));
        slide.setDuration(180); slide.addUpdateListener(a -> indicator.setTranslationX((Float) a.getAnimatedValue())); slide.start();
    }
    private float indicatorPosition(int index) {
        return (footerFrame.getWidth() / 4f) * (tabPosition(index) + .5f) - dp(21);
    }
    private void focusSearch() {
        if (tab != 0) showTab(0);
        search.requestFocus();
        android.view.inputmethod.InputMethodManager keyboard = (android.view.inputmethod.InputMethodManager)
                getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.showSoftInput(search, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
    }
    private void renderFilters() {
        filters.removeAllViews();
        String[] names = {"All", "Running", "Approvals"};
        for (int i = 0; i < names.length; i++) {
            final int index = i;
            TextView chip = text(names[i], 12, filter == i ? Theme.onAccent() : Theme.text());
            chip.setGravity(Gravity.CENTER); chip.setPadding(dp(14), 0, dp(14), 0);
            chip.setBackground(Ui.rounded(getContext(), filter == i ? Theme.accent() : Theme.surfaceHigh(), 999));
            chip.setContentDescription(names[i] + " chats");
            chip.setOnClickListener(v -> { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); filter = index; renderFilters(); render(); });
            LayoutParams size = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)); size.rightMargin = dp(8); filters.addView(chip, size);
        }
    }
    private String taskSignature() {
        if (chat == null) return "";
        StringBuilder s = new StringBuilder();
        for (String id : IDS) {
            String chatId = chat.personaChatId(id);
            Conversation live = chat.liveConversation(chatId);
            Chat.Message m = live == null ? null : live.lastMessage();
            s.append(chatId).append(':').append(live != null && live.isBusy()).append(':')
                    .append(m != null && !m.approve.isEmpty()).append(';');
        }
        for (CustomAgents.Agent agent : CustomAgents.list(getContext())) {
            String chatId = chat.personaChatId(agent.id);
            Conversation live = chat.liveConversation(chatId);
            Chat.Message m = live == null ? null : live.lastMessage();
            s.append(chatId).append(':').append(live != null && live.isBusy()).append(':')
                    .append(m != null && !m.approve.isEmpty()).append(';');
        }
        return s.toString();
    }
    private void renderFooter() {
        footer.removeAllViews();
        String[] labels = {"Chats", "Tasks", "Approvals", "Settings"};
        int[] icons = {R.drawable.ic_chat, R.drawable.ic_list, R.drawable.ic_check, R.drawable.ic_settings};
        for (int position = 0; position < labels.length; position++) {
            final int index = tabOrder[position];
            int i = index;
            int color = tab == i ? Theme.accent() : Theme.muted();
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
        java.util.List<Integer> rows = new java.util.ArrayList<>();
        for (int i = 0; i < IDS.length; i++) rows.add(i);
        java.util.Collections.sort(rows, (a, b) -> Boolean.compare(pinned(IDS[b]), pinned(IDS[a])));
        for (int i : rows) {
            final String id = IDS[i];
            String chatId = chat == null ? "" : chat.personaChatId(id);
            Conversation live = chat == null ? null : chat.liveConversation(chatId);
            boolean running = live != null && live.isBusy();
            boolean approval = needsApproval(chatId, live);
            if ((filter == 1 && !running) || (filter == 2 && !approval)) continue;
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
            boolean unread = summary != null && summary.unread;
            row.addView(avatar(i, running, approval, unread), new LayoutParams(dp(52), dp(52)));
            LinearLayout copy = new LinearLayout(getContext()); copy.setOrientation(VERTICAL);
            LayoutParams copySize = new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            copySize.leftMargin = dp(12);
            LinearLayout top = new LinearLayout(getContext()); top.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = text(NAMES[i], 16, Theme.text()); name.setTypeface(Ui.medium()); name.setSingleLine(true);
            top.addView(name, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (summary != null && summary.updated > 0) {
                top.addView(text(MessageDates.label(summary.updated, System.currentTimeMillis()), 11, Theme.muted()));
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
            row.setOnLongClickListener(v -> { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); personaMenu(v, id, NAMES[i]); return true; });
            body.addView(row);
        }
        for (CustomAgents.Agent agent : CustomAgents.list(getContext())) {
            String chatId = chat == null ? "" : chat.personaChatId(agent.id);
            Conversation live = chat == null ? null : chat.liveConversation(chatId);
            boolean running = live != null && live.isBusy();
            boolean approval = needsApproval(chatId, live);
            if ((filter == 1 && !running) || (filter == 2 && !approval)) continue;
            Chat.Summary summary = chat == null ? null : chat.personaSummary(agent.id);
            String preview = summary == null || summary.title.isEmpty() ? "Start a conversation" : summary.title.replace('\n', ' ');
            if (!query.isEmpty() && !agent.name.toLowerCase(Locale.ROOT).contains(query)
                    && !preview.toLowerCase(Locale.ROOT).contains(query)) continue;
            shown++;
            LinearLayout row = new LinearLayout(getContext()); row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(10), dp(16), dp(10));
            row.setBackground(Ui.pressable(getContext(), 0x00000000, 0));
            row.setContentDescription("Open " + agent.name + " chat");
            TextView icon = text(agent.name.substring(0, 1).toUpperCase(Locale.ROOT), 21, Theme.onAccent());
            icon.setGravity(Gravity.CENTER); icon.setTypeface(Typeface.DEFAULT_BOLD);
            icon.setBackground(Ui.rounded(getContext(), Theme.accent(), 999));
            row.addView(icon, new LayoutParams(dp(52), dp(52)));
            LinearLayout copy = new LinearLayout(getContext()); copy.setOrientation(VERTICAL);
            LayoutParams copySize = new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1); copySize.leftMargin = dp(12);
            LinearLayout top = new LinearLayout(getContext()); top.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = text(agent.name, 16, Theme.text()); name.setTypeface(Ui.medium()); name.setSingleLine(true);
            top.addView(name, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (summary != null && summary.updated > 0) top.addView(text(MessageDates.label(summary.updated, System.currentTimeMillis()), 11, Theme.muted()));
            copy.addView(top);
            TextView style = text("Custom agent", 11, Theme.accent()); style.setPadding(0, dp(2), 0, dp(2)); copy.addView(style);
            TextView last = text(preview, 13, Theme.muted()); last.setSingleLine(true);
            last.setEllipsize(android.text.TextUtils.TruncateAt.END); copy.addView(last); row.addView(copy, copySize);
            row.setOnClickListener(v -> { if (chat != null) host.openPersona(agent.id); else Toast.makeText(getContext(), "Preparing chat", Toast.LENGTH_SHORT).show(); });
            row.setOnLongClickListener(v -> { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); personaMenu(v, agent.id, agent.name); return true; });
            body.addView(row);
        }
        if (shown == 0) empty(filter == 1 ? "No personas are running a task." : filter == 2 ? "No personas need approval." : "No matching chats");
    }
    private void addAgentDialog() {
        Context c = getContext();
        LinearLayout form = new LinearLayout(c); form.setOrientation(VERTICAL);
        form.setPadding(dp(20), dp(4), dp(20), 0);
        EditText name = new EditText(c); name.setSingleLine(true); name.setHint("Agent name");
        name.setContentDescription("Agent name");
        name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(40)});
        EditText style = new EditText(c); style.setHint("Role and response style (optional)");
        style.setContentDescription("Agent role and response style"); style.setMinLines(2); style.setMaxLines(5);
        style.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(500)});
        form.addView(name); form.addView(style);
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(c).setTitle("Add agent")
                .setMessage("Create a separate chat agent. Its role never overrides safety rules.")
                .setView(form).setNegativeButton(R.string.cancel, null).setPositiveButton("Create", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String id = CustomAgents.add(c, name.getText().toString(), style.getText().toString());
            if (id.isEmpty()) { name.setError("Enter a name, up to 40 characters (maximum 30 agents)."); return; }
            dialog.dismiss(); render();
            if (chat != null) host.openPersona(id);
        }));
        dialog.show();
    }
    private boolean pinned(String persona) {
        return getContext().getSharedPreferences("termant_home", Context.MODE_PRIVATE).getBoolean("pin:" + persona, false);
    }
    private boolean needsApproval(String chatId, Conversation live) {
        Chat.Message m = live == null ? null : live.lastMessage();
        if (live != null) return m != null && !m.approve.isEmpty();
        for (Chat.TaskSummary task : savedTasks) if (task.awaitingApproval && task.chatId.equals(chatId)) return true;
        return false;
    }
    private void personaMenu(View anchor, String persona, String name) {
        Context c = getContext(); PopupMenu menu = new PopupMenu(c, anchor);
        if (!persona.startsWith("custom_"))
            menu.getMenu().add("Call").setOnMenuItemClickListener(item -> { host.callPersona(persona); return true; });
        menu.getMenu().add(pinned(persona) ? "Unpin" : "Pin").setOnMenuItemClickListener(item -> {
            c.getSharedPreferences("termant_home", Context.MODE_PRIVATE).edit().putBoolean("pin:" + persona, !pinned(persona)).apply(); render(); return true;
        });
        boolean muted = Config.personaVoiceMuted(c, persona);
        menu.getMenu().add(muted ? "Unmute Voice" : "Mute Voice").setOnMenuItemClickListener(item -> {
            Config.setPersonaVoiceMuted(c, persona, !muted);
            if (!muted && chat != null && persona.equals(Config.persona(c))) {
                TermService service = TermService.get(); if (service != null) service.cancelStreamingVoice();
                ReplySpeech.stop();
            }
            Toast.makeText(c, muted ? "Voice unmuted for " + name : "Automatic voice muted for " + name, Toast.LENGTH_SHORT).show(); return true;
        });
        menu.getMenu().add("Edit Style").setOnMenuItemClickListener(item -> {
            EditText input = new EditText(c); input.setMinLines(3); input.setMaxLines(6);
            input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(500)});
            input.setText(Config.personaStyle(c, persona));
            new android.app.AlertDialog.Builder(c).setTitle("Style · " + name).setMessage(R.string.persona_style_help).setView(input)
                    .setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.save, (d, w) -> Config.setPersonaStyle(c, persona, input.getText().toString())).show();
            return true;
        });
        menu.getMenu().add("Clear Chat").setOnMenuItemClickListener(item -> {
            new android.app.AlertDialog.Builder(c).setTitle("Clear " + name + " chat?")
                    .setMessage("This removes this persona’s saved chat. Running tasks are never stopped by this action.")
                    .setNegativeButton(R.string.cancel, null).setPositiveButton("Clear", (d, w) -> {
                        if (chat == null || !chat.clearPersona(persona)) Toast.makeText(c, "Wait for this persona’s task to finish.", Toast.LENGTH_LONG).show();
                        else { tasksGeneration++; savedTasksLoading = false; savedTasksRead = 0; savedTasks = java.util.Collections.emptyList(); savedTasks(); render(); }
                    }).show();
            return true;
        });
        menu.show();
    }
    private View avatar(int i, boolean running, boolean approval, boolean unread) {
        FrameLayout frame = new FrameLayout(getContext());
        GradientDrawable circle = new GradientDrawable(); circle.setShape(GradientDrawable.OVAL);
        circle.setColor(Theme.isLight() ? TINTS[i] : 0xff292c28); circle.setStroke(dp(2), RINGS[i]);
        frame.setBackground(circle);
        TextView initial = text(i == 3 ? "M" : NAMES[i].substring(0, 1), 21, Theme.isLight() ? 0xff353d38 : 0xfff5f2e9);
        initial.setTypeface(Typeface.DEFAULT_BOLD); initial.setGravity(Gravity.CENTER);
        frame.addView(initial, new FrameLayout.LayoutParams(-1, -1));
        if (running || approval || unread) {
            View dot = new View(getContext()) { @Override protected void onDetachedFromWindow() { clearAnimation(); super.onDetachedFromWindow(); } };
            GradientDrawable mark = new GradientDrawable(); mark.setShape(GradientDrawable.OVAL);
            mark.setColor(approval ? 0xffe4aa4d : running ? Theme.accent() : Theme.code()); mark.setStroke(dp(2), Theme.bg()); dot.setBackground(mark);
            dot.setContentDescription(approval ? "Approval pending" : running ? "Task running" : "Unread reply");
            FrameLayout.LayoutParams pos = new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.RIGHT | Gravity.BOTTOM); frame.addView(dot, pos);
            if (running && !approval) {
                android.view.animation.AlphaAnimation pulse = new android.view.animation.AlphaAnimation(.55f, 1f);
                pulse.setDuration(900); pulse.setRepeatMode(android.view.animation.Animation.REVERSE);
                pulse.setRepeatCount(android.view.animation.Animation.INFINITE); dot.startAnimation(pulse);
            }
        }
        return frame;
    }
    private java.util.List<Chat.TaskSummary> savedTasks() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (chat != null && !savedTasksLoading && (savedTasksRead == 0 || now - savedTasksRead >= 10000)) {
            savedTasksRead = now; savedTasksLoading = true;
            final Chat source = chat; final int generation = tasksGeneration;
            final java.util.Set<String> busy = new java.util.HashSet<>();
            for (Conversation c : source.activeTasks()) busy.add(c.id());
            new Thread(() -> {
                java.util.List<Chat.TaskSummary> loaded = source.taskHistoryFor(busy);
                handler.post(() -> {
                    if (chat != source || tasksGeneration != generation) return;
                    savedTasksLoading = false; savedTasks = loaded;
                    if (isAttachedToWindow()) render();
                });
            }, "termant-task-summaries").start();
        }
        return savedTasks;
    }
    private void renderTasks() {
        heading("Tasks");
        if (chat == null) { empty("Preparing tasks…"); return; }
        java.util.List<Conversation> active = chat.activeTasks();
        java.util.List<Chat.TaskSummary> saved = savedTasks();
        if (active.isEmpty() && saved.isEmpty()) { empty("◇  No tasks yet. Start a chat to see work here."); return; }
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
            card.setOnClickListener(v -> { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); host.showQuestion(); }); addCard(card); found = true;
        }
        for (Chat.TaskSummary task : savedTasks()) {
            if (!task.awaitingApproval) continue;
            LinearLayout card = card();
            TextView title = text("Command approval in chat", 15, Theme.text()); title.setTypeface(Ui.medium()); card.addView(title);
            TextView message = text(task.title, 13, Theme.muted()); message.setMaxLines(2);
            message.setEllipsize(android.text.TextUtils.TruncateAt.END); message.setPadding(0, dp(8), 0, dp(8)); card.addView(message);
            card.addView(text("Open chat to review  ›", 14, Theme.accent()));
            card.setContentDescription("Review command approval: " + task.title);
            card.setOnClickListener(v -> { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); host.openConversation(task.chatId); }); addCard(card); found = true;
        }
        if (!found) empty("✓  Nothing needs approval right now.");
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
    @Override protected void onDetachedFromWindow() { handler.removeCallbacks(refreshClock); if (slide != null) slide.cancel(); super.onDetachedFromWindow(); }
}
