package com.termant.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The chat screen: messages, suggestions when empty, and the message box. */
final class ChatView extends LinearLayout implements Chat.Listener, ReplySpeech.Listener {
    interface Host {
        void onChats();
        void onOpenTerminal();

        /** The voice row's own hand: the listening that keeps listening. */
        void onVoiceToggle();

        void onSettings();

        void onScreenAgent();

        void onOpenBrowser();

        void onPickWorkspace();

        void onPickModel();

        void onOpenArena();

        /** The user wants to send a picture or a file with the message. */
        void onAttach();

        /** The voice call: a full-screen call, inside the app. */
        void onCall();
    }

    private final int BG = Theme.bg(), SURFACE = Theme.surface(),
            SURFACE_HIGH = Theme.surfaceHigh(), TEXT = Theme.text(), MUTED = Theme.muted(),
            ACCENT = Theme.accent(), ON_ACCENT = Theme.onAccent(), ERROR = Theme.error(),
            OUTLINE = Theme.outline();
    /** The pictures of the four ideas on the first screen, in the order of R.array.chat_ideas. */
    private static final int[] IDEA_ICONS = {
            R.drawable.ic_bell, R.drawable.ic_timer, R.drawable.ic_battery, R.drawable.ic_code};
    private static final Pattern INLINE = Pattern.compile("\\*\\*(.+?)\\*\\*|`([^`\n]+)`");

    private TextView dynamicTitle;
    private TextView personaAvatar, personaStatus;
    private View legacyMenu, legacyMark, headerCall, headerScreen;
    private boolean messengerMode = true;
    private TextView callBanner;
    private final android.os.Handler callBannerHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable callBannerTick = new Runnable() {
        @Override public void run() {
            if (callBanner == null) return;
            boolean live = CallActivity.isCallLive();
            callBanner.setVisibility(live ? VISIBLE : GONE);
            if (live) {
                long seconds = CallActivity.callElapsedMillis() / 1000;
                callBanner.setText(String.format(java.util.Locale.US, "Call in progress  ·  %02d:%02d   ›", seconds / 60, seconds % 60));
                callBannerHandler.postDelayed(this, 1000);
            }
        }
    };
    void refreshCallBanner() {
        callBannerHandler.removeCallbacks(callBannerTick);
        callBannerTick.run();
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (scroll != null && "gallery".equals(ChatWallpaper.mode(getContext()))) applyWallpaper();
    }
    @Override protected void onDetachedFromWindow() {
        callBannerHandler.removeCallbacks(callBannerTick);
        wallpaperGeneration++;
        super.onDetachedFromWindow();
    }
    private View dynamicNewChat, dynamicTerminal, dynamicAttach, dynamicCall;
    private LinearLayout dynamicShortcuts;
    private android.widget.HorizontalScrollView dynamicShortcutsScroll;
    private float dynamicBodySize = Ui.BODY;
    private int dynamicBubbleRadius = 20;
    private int dynamicBubbleColor = Theme.isLight() ? 0xffd9fdd3 : 0xff005c4b;
    private boolean dynamicCompact, dynamicBubbleLeft;

    private final Host host;
    private final float density;
    private final LinearLayout list;
    private final ScrollView scroll;
    private int wallpaperGeneration;
    private final EditText input;
    private final ImageView send;
    /** The model and the folder, as the ☰ menu says them. */
    private TextView workspaceChip, modelChip;
    private TextView apiChip;
    private final ImageView voiceMic;
    /** The ear's own line: listening, or the line speaking. */
    private final TextView voiceState;
    private final VoiceOrb voiceOrb;
    /** Everything that used to fill the screen, now one tap deep. */
    private LinearLayout menuPanel;
    private boolean menuOpen;
    private boolean earOpen;
    private Chat chat;
    /** Files waiting to go with the next message, as paths inside Ubuntu. */
    private final java.util.List<String> attached = new java.util.ArrayList<>();
    private static final class ComposerState {
        String text = "", quoteText = "", quoteAuthor = "";
        final java.util.List<String> files = new java.util.ArrayList<>();
    }
    private final java.util.Map<String, ComposerState> composers = new java.util.HashMap<>();
    private String composerChatId = "";

    private LinearLayout attachRow;
    private LinearLayout quoteRow;
    private TextView quotePreview;
    private String quoteText = "", quoteAuthor = "";
    /** The offer of skills that rises while the user types an @ in the box. */
    private Skills.Sheet skillSheet;
    private int skillSheetStart = -1;
    private boolean skillSheetSkipped;
    /** The text of the reply being written, and what the list looked like when it was built. */
    private TextView writing;
    // Only new replies animate. Stored text and speech always keep the original words.
    private Chat.Message revealMessage;
    private ReplyWordReveal reveal;
    private boolean revealScheduled;
    private final android.os.Handler revealHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable revealTick = new Runnable() {
        @Override public void run() {
            revealScheduled = false;
            if (chat == null || reveal == null || revealMessage == null) return;
            int index = chat.messages().indexOf(revealMessage);
            if (index < 0) { clearReveal(); return; }
            boolean atEnd = scroll.getScrollY() + scroll.getHeight() >= list.getBottom() - dp(96);
            reveal.advance();
            if (index < rowTexts.size() && rowTexts.get(index) != null)
                rowTexts.get(index).setText(format(reveal.visible()));
            if (atEnd) scroll.post(() -> scroll.scrollTo(0, Math.max(0, list.getBottom() - scroll.getHeight())));
            scheduleReveal();
        }
    };

    private void clearReveal() {
        revealHandler.removeCallbacks(revealTick);
        revealScheduled = false;
        revealMessage = null; reveal = null;
    }

    private void scheduleReveal() {
        if (!revealScheduled && reveal != null && reveal.hasNext()) {
            revealScheduled = true;
            revealHandler.postDelayed(revealTick, 35);
        }
    }

    private String replyWords(Chat.Message message) {
        return message == revealMessage && reveal != null ? reveal.visible() : message.text;
    }
    /** The last rendered chat and its message count: a row that arrived after that may come in. */
    private Chat seenChat;
    private int seenCount;
    private String shape = "";
    /** One word per row of the last build: the same word means the row is kept, not rebuilt. */
    private final java.util.List<String> rowSigs = new java.util.ArrayList<>();
    /** The playback control belongs to one message, even when rows are reused. */
    private final java.util.IdentityHashMap<Chat.Message, TextView> replyControls = new java.util.IdentityHashMap<>();

    /** The words of each row (its text, or its bubble): the row that is being written keeps it. */
    private final java.util.List<TextView> rowTexts = new java.util.ArrayList<>();

    /** What one row says, in words: user, who, failed, whether it has words, the note, the steps, the pictures. */
    private String rowSig(Chat.Message m, boolean working, String prompt) {
        // the who of a reply is the persona: a new speaker is a new row
        return m.user + "|" + m.first + "|" + m.failed + "|" + m.text.isEmpty() + "|" + m.note
                + "|" + m.providerIssue + "|" + m.progress + "|" + m.browserCard + "|" + (m.browserCard ? ChatBrowser.serial() : 0) + "|" + ChatBrowser.active(m) + "|" + ChatBrowser.domain(m) + "|" + ChatBrowser.previewVersion(m) + "|" + m.pictures.size() + "|" + working + "|" + prompt
                + "|" + (m.persona == null ? Config.persona(getContext()) : m.persona)
                + "|" + m.quoteText + "|" + m.quoteAuthor
                + "|" + m.approve.isEmpty() + "|" + (m.ms > 0)
                + "|" + (messengerMode ? m.createdAt + "|" + dateLabel(m) : "legacy");
    }
    /** The tasks running behind this chat: one chip a task, above the messages. */
    private LinearLayout modeRow;
    /** Who speaks: the persona, a tap away from the modes. */
    private LinearLayout personaRow;
    /** The work in progress, one line above the box: the process and the line it is on. */
    private StatusRow statusRow;
    private LinearLayout taskRow;
    private android.widget.HorizontalScrollView taskScroll;
    private final java.util.LinkedHashMap<Conversation, TextView> taskChips = new java.util.LinkedHashMap<>();
    private final android.os.Handler tick = new android.os.Handler(android.os.Looper.getMainLooper());
    /** Once a second the chips say how long the task has run; the chips themselves change less often. */
    private final Runnable tickRun = new Runnable() {
        @Override
        public void run() {
            if (chat == null || taskChips.isEmpty()) return;
            boolean any = false;
            for (java.util.Map.Entry<Conversation, TextView> e : taskChips.entrySet()) {
                if (!e.getKey().isBusy()) continue;
                e.getValue().setText(chipLine(e.getKey()));
                any = true;
            }
            if (any) tick.postDelayed(this, 1000);
        }
    };

    ChatView(Context context, Host host) {
        super(context);
        this.host = host;
        density = getResources().getDisplayMetrics().density;
        setOrientation(VERTICAL);
        setBackgroundColor(BG);

        // top bar: the menu, the name with the line's status, a new chat, the terminal
        LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(SURFACE);
        bar.setPadding(dp(8), dp(10), dp(8), dp(10));

        ImageView backToChats = Ui.iconButton(context, R.drawable.ic_back, "Chats", TEXT, 34, 20);
        backToChats.setOnClickListener(v -> ChatView.this.host.onChats());
        bar.addView(backToChats, new LayoutParams(dp(34), dp(40)));
        ImageView menu = Ui.iconButton(context, R.drawable.ic_menu,
                context.getString(R.string.menu_title), TEXT, 36, 22);
        menu.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                showHistory();
            }
        });
        pressScale(menu);
        legacyMenu = menu;
        menu.setVisibility(GONE);
        bar.addView(menu, new LayoutParams(dp(36), dp(40)));

        // An original decorative mark, not a talking avatar.
        ImageView mark = Ui.image(context, R.drawable.ic_sparkle, 0xffc7a75d);
        mark.setPadding(dp(8), dp(8), dp(8), dp(8));
        mark.setBackground(Ui.rounded(context, 0xff25251e, 18));
        LayoutParams markSize = new LayoutParams(dp(34), dp(34));
        markSize.leftMargin = dp(6);
        legacyMark = mark;
        mark.setVisibility(GONE);
        bar.addView(mark, markSize);
        // Keep the name and actions readable on narrow phones and split screens.
        if (getResources().getConfiguration().screenWidthDp < 360) mark.setVisibility(GONE);

        personaAvatar = new TextView(context);
        personaAvatar.setGravity(Gravity.CENTER);
        personaAvatar.setTypeface(Ui.medium());
        personaAvatar.setTextSize(16);
        personaAvatar.setVisibility(GONE);
        bar.addView(personaAvatar, new LayoutParams(dp(38), dp(38)));

        LinearLayout nameBlock = new LinearLayout(context);
        nameBlock.setOrientation(VERTICAL);
        nameBlock.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(context);
        dynamicTitle = title;
        title.setText("Termant");
        title.setTextColor(TEXT);
        title.setTextSize(Ui.TITLE);
        title.setTypeface(Ui.medium());
        title.setSingleLine(true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(dp(8), 0, 0, 0);
        nameBlock.addView(title);
        personaStatus = new TextView(context);
        personaStatus.setTextSize(11);
        personaStatus.setTextColor(MUTED);
        personaStatus.setPadding(dp(8), dp(1), 0, 0);
        personaStatus.setVisibility(GONE);
        nameBlock.addView(personaStatus);
        bar.addView(nameBlock, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        // the line's status: a saved key means the paid API, otherwise the free allowance
        apiChip = new TextView(context);
        apiChip.setVisibility(GONE);
        apiChip.setGravity(Gravity.CENTER);
        apiChip.setTextSize(11);
        apiChip.setTypeface(Ui.medium());
        apiChip.setSingleLine(true);
        apiChip.setPadding(dp(9), 0, dp(9), 0);
        apiChip.setContentDescription(context.getString(R.string.api_status));
        apiChip.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                ChatView.this.host.onPickModel();
            }
        });
        pressScale(apiChip);
        LayoutParams apiSize = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(24));
        apiSize.rightMargin = dp(2);
        bar.addView(apiChip, apiSize);
        refreshApiChip();

        ImageView fresh = Ui.iconButton(context, R.drawable.ic_compose,
                context.getString(R.string.chat_new_description), TEXT, 34, 20);
        fresh.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (chat != null) chat.clear();
            }
        });
        dynamicNewChat = fresh;
        fresh.setVisibility(GONE);
        pressScale(fresh);
        bar.addView(fresh, new LayoutParams(dp(34), dp(40)));

        ImageView terminal = Ui.iconButton(context, R.drawable.ic_terminal,
                context.getString(R.string.chat_terminal_description), TEXT, 36, 20);
        terminal.setPadding(dp(9), dp(8), dp(9), dp(8));
        terminal.setBackground(Ui.chip(context, SURFACE_HIGH, 18));
        terminal.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                ChatView.this.host.onOpenTerminal();
            }
        });
        dynamicTerminal = terminal;
        terminal.setVisibility(GONE);
        LayoutParams terminalSize = new LayoutParams(dp(38), dp(36));
        terminalSize.leftMargin = dp(4);
        pressScale(terminal);
        bar.addView(terminal, terminalSize);

        ImageView screenControl = Ui.iconButton(context, R.drawable.ic_eye, "Screen control", TEXT, 36, 20);
        screenControl.setOnClickListener(v -> ChatView.this.host.onScreenAgent());
        screenControl.setVisibility(GONE);
        headerScreen = screenControl;
        bar.addView(screenControl, new LayoutParams(dp(36), dp(40)));
        ImageView callHeader = Ui.iconButton(context, R.drawable.ic_call, context.getString(R.string.call_gvoice), TEXT, 36, 20);
        callHeader.setOnClickListener(v -> ChatView.this.host.onCall());
        callHeader.setVisibility(GONE);
        headerCall = callHeader;
        bar.addView(callHeader, new LayoutParams(dp(36), dp(40)));

        ImageView more = Ui.iconButton(context, R.drawable.ic_more,
                context.getString(R.string.chat_more), TEXT, 34, 22);
        more.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { showMore(v); }
        });
        bar.addView(more, new LayoutParams(dp(34), dp(40)));
        addView(bar);
        callBanner = new TextView(context);
        callBanner.setTextColor(0xffffffff);
        callBanner.setTextSize(13);
        callBanner.setTypeface(Ui.medium());
        callBanner.setGravity(Gravity.CENTER);
        callBanner.setBackgroundColor(0xff216d50);
        callBanner.setContentDescription("Return to call");
        callBanner.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { CallActivity.returnToCall(getContext()); }
        });
        addView(callBanner, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(32)));
        callBanner.setVisibility(GONE);

        // the menu under the bar: everything that used to fill the screen —
        // the earlier chats, the settings, the model, the folder, Arena,
        // who speaks, and the mode the chat works in
        menuPanel = buildMenu();
        addView(menuPanel, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // tasks running behind this chat: a chip each, a tap brings that chat on screen
        taskRow = new LinearLayout(context);
        taskRow.setOrientation(HORIZONTAL);
        taskRow.setGravity(Gravity.CENTER_VERTICAL);
        taskRow.setPadding(dp(10), dp(2), dp(10), dp(2));
        taskScroll = new android.widget.HorizontalScrollView(context);
        taskScroll.setHorizontalScrollBarEnabled(false);
        taskScroll.addView(taskRow);
        addView(taskScroll);

        // messages
        list = new LinearLayout(context);
        list.setOrientation(VERTICAL);
        list.setPadding(dp(14), dp(8), dp(14), dp(10));
        scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.addView(list);
        applyWallpaper();
        addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // the ear's own line: it says so only while it listens or the line speaks
        LinearLayout voiceLine = new LinearLayout(context);
        voiceLine.setGravity(Gravity.CENTER_VERTICAL);
        voiceOrb = new VoiceOrb(context);
        voiceOrb.setVisibility(GONE);
        voiceLine.addView(voiceOrb, new LayoutParams(dp(48), dp(48)));
        voiceState = new TextView(context);
        voiceState.setTextSize(Ui.CAPTION);
        voiceState.setTextColor(MUTED);
        voiceState.setSingleLine(true);
        voiceState.setPadding(dp(14), 0, dp(14), dp(2));
        voiceLine.addView(voiceState);
        addView(voiceLine);
        voiceState.setVisibility(GONE);
        refreshVoiceRow();
        // the voice says when it begins and ends; the line shows it
        Speak.setChime(new Speak.Chime() {
            @Override
            public void voiceChanged(boolean speaking) {
                ChatView.this.post(new Runnable() {
                    @Override
                    public void run() {
                        refreshVoiceRow();
                    }
                });
            }
        });

        // message box
        LinearLayout pill = new LinearLayout(context);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(Ui.rounded(context, SURFACE_HIGH, 28));
        pill.setPadding(dp(5), dp(5), dp(5), dp(5));
        ImageView plus = Ui.iconButton(context, R.drawable.ic_plus, context.getString(R.string.attach_file), MUTED, 42, 22);
        plus.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                ChatView.this.host.onAttach();
            }
        });
        dynamicAttach = plus;
        pressScale(plus);
        pill.addView(plus, new LayoutParams(dp(42), dp(42)));
        input = new EditText(context);
        input.setHint(R.string.ask_hint);
        input.setHintTextColor(MUTED);
        input.setTextColor(TEXT);
        input.setTextSize(16);
        input.setBackground(null);
        input.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        input.setMinHeight(dp(42));
        input.setPadding(dp(4), dp(10), 0, dp(10));
        input.setMaxLines(5);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                // A letter arrived: offer the skills that fit. A letter went away:
                // the sheet goes with it, and a sheet that is gone stays gone, so
                // it can never rise again over a message that is being corrected.
                if (c > 0) offerSkills();
                else hideSkillSheet();
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
            }
        });
        pill.addView(input, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        // the ear: open it, and the words go into the box
        voiceMic = Ui.iconButton(context, R.drawable.ic_mic, context.getString(R.string.ask_voice), MUTED, 42, 22);
        voiceMic.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                // open the ear; close it; or, while the voice speaks, cut it off and open it
                ChatView.this.host.onVoiceToggle();
            }
        });
        pressScale(voiceMic);
        pill.addView(voiceMic, new LayoutParams(dp(42), dp(42)));

        ImageView call = Ui.iconButton(context, R.drawable.ic_call, context.getString(R.string.call_gvoice), MUTED, 42, 22);
        call.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                ChatView.this.host.onCall();
            }
        });
        dynamicCall = call;
        pressScale(call);
        pill.addView(call, new LayoutParams(dp(42), dp(42)));

        send = Ui.iconButton(context, R.drawable.ic_arrow_up, context.getString(R.string.ask_send), ON_ACCENT, 42, 22);
        send.setBackground(Ui.pressable(context, ACCENT, 21));
        send.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (chat == null) return;
                if (chat.isBusy()) chat.stop();
                else submit(input.getText().toString());
            }
        });
        LayoutParams sendSize = new LayoutParams(dp(42), dp(42));
        sendSize.leftMargin = dp(2);
        pressScale(send);
        pill.addView(send, sendSize);

        // Optional user/agent-created draft shortcuts; recovery remains in the permanent menu.
        dynamicShortcuts = new LinearLayout(context);
        dynamicShortcuts.setOrientation(HORIZONTAL);
        dynamicShortcuts.setPadding(dp(10), dp(3), dp(10), dp(3));
        dynamicShortcutsScroll = new android.widget.HorizontalScrollView(context);
        dynamicShortcutsScroll.setHorizontalScrollBarEnabled(false);
        dynamicShortcutsScroll.addView(dynamicShortcuts);
        addView(dynamicShortcutsScroll);

        // the files that go with the next message: a name each, a tap takes one off again
        attachRow = new LinearLayout(context);
        attachRow.setPadding(dp(12), dp(4), dp(12), 0);
        android.widget.HorizontalScrollView attachScroll = new android.widget.HorizontalScrollView(context);
        attachScroll.setHorizontalScrollBarEnabled(false);
        attachScroll.addView(attachRow);
        addView(attachScroll);
        attachRow.setVisibility(GONE);

        quoteRow = new LinearLayout(context);
        quoteRow.setGravity(Gravity.CENTER_VERTICAL);
        quoteRow.setPadding(dp(12), dp(5), dp(8), dp(5));
        quoteRow.setBackground(Ui.rounded(context, Theme.surface(), 12));
        quotePreview = new TextView(context);
        quotePreview.setTextColor(Theme.text()); quotePreview.setTextSize(13); quotePreview.setMaxLines(2);
        quotePreview.setEllipsize(android.text.TextUtils.TruncateAt.END);
        quoteRow.addView(quotePreview, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageView cancelQuote = Ui.iconButton(context, R.drawable.ic_close, "Cancel reply", Theme.muted(), 40, 20);
        cancelQuote.setOnClickListener(v -> clearQuote());
        quoteRow.addView(cancelQuote, new LayoutParams(dp(40), dp(40)));
        LayoutParams quoteSize = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        quoteSize.setMargins(dp(12), dp(4), dp(12), 0);
        addView(quoteRow, quoteSize); quoteRow.setVisibility(GONE);

        // the work in progress, the way it is now: which process, the line it is on,
        // and the screen's own window while the screen is the work
        statusRow = new StatusRow(context);
        LayoutParams statusSize = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusSize.leftMargin = dp(10);
        statusSize.rightMargin = dp(10);
        statusSize.bottomMargin = dp(2);
        addView(statusRow, statusSize);

        FrameLayout wrap = new FrameLayout(context);
        wrap.setPadding(dp(12), dp(4), dp(12), dp(12));
        wrap.addView(pill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(wrap);
        applyDynamicUi();
    }

    /** Keep gallery decoding off the UI thread; stale results never replace a newer choice. */
    void applyWallpaper() {
        final int generation = ++wallpaperGeneration;
        final Context app = getContext().getApplicationContext();
        scroll.setBackground(ChatWallpaper.drawable(app, null));
        if (!"gallery".equals(ChatWallpaper.mode(app))) return;
        final String uri = ChatWallpaper.uri(app);
        final java.lang.ref.WeakReference<ChatView> ref = new java.lang.ref.WeakReference<>(this);
        new Thread(() -> {
            final android.graphics.Bitmap image = ChatWallpaper.load(app, uri);
            if (image == null) return;
            ChatView view = ref.get();
            if (view == null || !view.isAttachedToWindow()) { image.recycle(); return; }
            if (!view.post(() -> {
                ChatView target = ref.get();
                if (target == null || !target.isAttachedToWindow() || target.wallpaperGeneration != generation
                        || !"gallery".equals(ChatWallpaper.mode(app)) || !uri.equals(ChatWallpaper.uri(app))) {
                    image.recycle(); return;
                }
                target.scroll.setBackground(ChatWallpaper.drawable(app, image));
            })) image.recycle();
        }, "termant-wallpaper").start();
    }

    /** Apply supported runtime settings without recreating the chat or clearing its draft. */
    void applyDynamicUi() {
        Context c = getContext();
        org.json.JSONObject config = DynamicUi.load(c);
        dynamicTitle.setText(config.optString("appTitle", config.optString("title", Config.personaName(c, Config.persona(c)))));
        input.setHint(earOpen ? c.getString(R.string.voice_listening) : config.optString("hint", c.getString(R.string.ask_hint)));
        org.json.JSONObject style = config.optJSONObject("chatStyle");
        dynamicBodySize = style != null && style.has("fontSize") ? style.optInt("fontSize") : config.optInt("body_sp", (int) Ui.BODY);
        dynamicBubbleRadius = style != null ? style.optInt("bubbleRadius", 20) : 20;
        input.setTextSize(config.has("body_sp") || (style != null && style.has("fontSize")) ? dynamicBodySize : 16);
        setBackgroundColor(config.has("background") ? android.graphics.Color.parseColor(config.optString("background")) : BG);
        dynamicBubbleColor = config.has("bubble") ? android.graphics.Color.parseColor(config.optString("bubble")) : (Theme.isLight() ? 0xffd9fdd3 : 0xff005c4b);
        dynamicCompact = "compact".equals(config.optString("density"));
        dynamicBubbleLeft = "left".equals(config.optString("bubble_side"));
        list.setPadding(dp(dynamicCompact ? 8 : 14), dp(dynamicCompact ? 4 : 8),
                dp(dynamicCompact ? 8 : 14), dp(dynamicCompact ? 6 : 10));
        org.json.JSONObject show = config.optJSONObject("show");
        if (show == null) show = new org.json.JSONObject();
        dynamicNewChat.setVisibility(show.optBoolean("new_chat", true) ? VISIBLE : GONE);
        dynamicTerminal.setVisibility(show.optBoolean("terminal", true) ? VISIBLE : GONE);
        dynamicAttach.setVisibility(show.optBoolean("attachment", true) ? VISIBLE : GONE);
        voiceMic.setVisibility(earOpen || show.optBoolean("voice", true) ? VISIBLE : GONE);
        dynamicCall.setVisibility(!messengerMode && show.optBoolean("call", true) ? VISIBLE : GONE);
        updateMessengerHeader();
        dynamicShortcuts.removeAllViews();
        org.json.JSONArray shortcuts = config.optJSONArray("shortcuts");
        if (shortcuts != null) for (int i = 0; i < shortcuts.length(); i++) {
            org.json.JSONObject item = shortcuts.optJSONObject(i);
            if (item == null) continue;
            final String prompt = item.optString("prompt");
            TextView shortcut = new TextView(c);
            shortcut.setText(item.optString("label"));
            shortcut.setTextColor(TEXT);
            shortcut.setTextSize(Ui.LABEL);
            shortcut.setSingleLine(true);
            shortcut.setPadding(dp(12), dp(8), dp(12), dp(8));
            shortcut.setBackground(Ui.chip(c, SURFACE_HIGH, 16));
            shortcut.setOnClickListener(v -> new android.app.AlertDialog.Builder(c)
                    .setTitle(R.string.dynamic_ui_preview).setMessage(prompt)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.dynamic_ui_add_draft, (dialog, which) -> {
                        android.text.Editable draft = input.getText();
                        if (draft.length() > 0) draft.append("\n");
                        draft.append(prompt);
                        input.setSelection(input.length());
                        input.requestFocus();
                    }).show());
            LayoutParams size = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            size.rightMargin = dp(6);
            dynamicShortcuts.addView(shortcut, size);
        }
        dynamicShortcutsScroll.setVisibility(dynamicShortcuts.getChildCount() == 0 ? GONE : VISIBLE);
        if (chat != null) {
            // Rebuild just message rows so font/bubble changes take effect. No chat state changes.
            rowSigs.clear(); rowTexts.clear(); replyControls.clear(); writing = null; shape = "\u0000";
            onChatChanged();
        }
    }

    /** Messenger navigation keeps the older controls available in the overflow menu. */
    void setMessengerMode(boolean enabled) {
        messengerMode = true; // Every entry point uses the same messenger header.
        updateMessengerHeader();
        if (chat != null) { rowSigs.clear(); rowTexts.clear(); replyControls.clear(); shape = "\u0000"; onChatChanged(); }
    }

    private void updateMessengerHeader() {
        if (personaAvatar == null || dynamicNewChat == null || dynamicCall == null) return;
        org.json.JSONObject show = DynamicUi.load(getContext()).optJSONObject("show");
        boolean newChat = show == null || show.optBoolean("new_chat", true);
        boolean terminal = show == null || show.optBoolean("terminal", true);
        boolean call = show == null || show.optBoolean("call", true);
        legacyMenu.setVisibility(messengerMode ? GONE : VISIBLE);
        legacyMark.setVisibility(!messengerMode && getResources().getConfiguration().screenWidthDp >= 360 ? VISIBLE : GONE);
        dynamicNewChat.setVisibility(!messengerMode && newChat ? VISIBLE : GONE);
        dynamicTerminal.setVisibility(!messengerMode && terminal ? VISIBLE : GONE);
        apiChip.setVisibility(messengerMode ? GONE : VISIBLE);
        dynamicCall.setVisibility(!messengerMode && call ? VISIBLE : GONE);
        headerCall.setVisibility(messengerMode && call ? VISIBLE : GONE);
        headerScreen.setVisibility(messengerMode ? VISIBLE : GONE);
        personaAvatar.setVisibility(messengerMode ? VISIBLE : GONE);
        personaStatus.setVisibility(messengerMode ? VISIBLE : GONE);
        String persona = Config.persona(getContext());
        String name = Config.personaName(getContext(), persona);
        personaAvatar.setText(name.isEmpty() ? "T" : name.substring(0, 1));
        int ring = "ultron".equals(persona) ? 0xff7c858c : "jarvis".equals(persona) ? 0xff788e9f
                : "miss_minute".equals(persona) ? 0xffc28d4e : "friday".equals(persona) ? 0xff71977e : 0xffaa8740;
        GradientDrawable circle = new GradientDrawable(); circle.setShape(GradientDrawable.OVAL);
        circle.setColor(Theme.isLight() ? 0xffe7eee7 : 0xff30342d); circle.setStroke(dp(2), ring);
        personaAvatar.setBackground(circle); personaAvatar.setTextColor(Theme.isLight() ? 0xff253b30 : 0xfff2eee2);
        personaStatus.setText(earOpen ? "Listening" : CallActivity.isCallLive() ? "On call"
                : chat != null && chat.isBusy() ? "Working" : "Ready to chat");
    }

    void attach(Chat chat) {
        clearReveal();
        replyControls.clear();
        ReplySpeech.listen(this);
        this.chat = chat;
        chat.setListener(this);
        statusRow.bind(chat);
        closeMenu();
        onChatChanged();
    }

    void detach() {
        clearReveal();
        ReplySpeech.unlisten(this);
        replyControls.clear();
        if (chat != null) chat.setListener(null);
        chat = null;
        statusRow.bind(null);
        hideSkillSheet();
        tick.removeCallbacks(tickRun);
        taskChips.clear();
        if (taskRow != null) {
            taskRow.removeAllViews();
            taskScroll.setVisibility(GONE);
        }
    }

    /** Shows the chosen folder and model under the messages. */
    void refreshChips() {
        // the chip carries the folder's own name; the whole path is in the settings
        workspaceChip.setText(lastSegment(Config.workspaceName(getContext())));
        modelChip.setText(Config.modelName(getContext()));
        refreshPersonaRow();
        refreshApiChip();
    }

    /** The line's status, in the bar: a saved key is the paid API, else the free line. */
    private void refreshApiChip() {
        if (apiChip == null) return;
        Context c = getContext();
        if (dynamicTitle != null && !DynamicUi.load(c).has("title") && !DynamicUi.load(c).has("appTitle"))
            dynamicTitle.setText(Config.personaName(c, Config.persona(c)));
        boolean key = Config.hasModelKey(c);
        int green = 0xFF2FA860;
        int soft = key ? 0x222FA860 : 0x1F8A8A8A;
        apiChip.setText(key ? c.getString(R.string.api_paid) : c.getString(R.string.api_free));
        apiChip.setTextColor(key ? green : MUTED);
        GradientDrawable back = new GradientDrawable();
        back.setColor(soft);
        back.setCornerRadius(dp(12));
        apiChip.setBackground(back);
        // a small dot, green when the paid API is on
        int dot = key ? green : MUTED;
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(dot);
        d.setSize(dp(7), dp(7));
        apiChip.setCompoundDrawablesWithIntrinsicBounds(null, null, d, null);
        apiChip.setCompoundDrawablePadding(dp(5));
    }

    private void manualBrowserDialog() {
        Context c = getContext();
        EditText url = new EditText(c);
        url.setSingleLine(true); url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setHint("example.com ya https://example.com");
        new android.app.AlertDialog.Builder(c).setTitle("Manual in-chat browser")
                .setMessage("You control this page yourself. The agent cannot read, fill, submit, or view it. Only HTTPS addresses are supported; saved site cookies stay on this device. Existing running tasks must finish first.")
                .setView(url).setNegativeButton(R.string.cancel, null).setPositiveButton("Open", (d, w) -> {
                    String address = ChatBrowser.normalizeUrl(url.getText().toString());
                    if (!(c instanceof android.app.Activity) || chat == null || address.isEmpty()) {
                        android.widget.Toast.makeText(c, "Valid website address dalein (sirf HTTPS, bina credentials).", android.widget.Toast.LENGTH_LONG).show();
                    } else if (!ChatBrowser.begin((android.app.Activity) c, chat, address)) {
                        android.widget.Toast.makeText(c, "Wait for running tasks to finish before opening the browser.", android.widget.Toast.LENGTH_LONG).show();
                    }
                }).show();
    }

    /** The three-dot menu keeps actions separate from navigation. */
    private void showMore(View anchor) {
        final Context c = getContext();
        android.widget.PopupMenu popup = new android.widget.PopupMenu(c, anchor);
        popup.getMenu().add(0, 1, 0, R.string.chat_new);
        popup.getMenu().add(0, 2, 1, R.string.api_models_title);
        popup.getMenu().add(0, 3, 2, R.string.chat_terminal_description);
        popup.getMenu().add(0, 4, 3, R.string.history_share_this);
        popup.getMenu().add(0, 5, 4, R.string.settings);
        popup.getMenu().add(0, 6, 5, R.string.chat_clear);
        popup.getMenu().add(0, 7, 4, R.string.screen_agent_title);
        popup.getMenu().add(0, 10, 5, R.string.browser_open);
        popup.getMenu().add(0, 11, 5, "Manual in-chat browser");
        popup.getMenu().add(0, 12, 6, "Undo UI");
        popup.getMenu().add(0, 9, 6, R.string.dynamic_ui_reset);
        popup.getMenu().add(0, 8, 7, R.string.history_title);
        popup.setOnMenuItemClickListener(new android.widget.PopupMenu.OnMenuItemClickListener() {
            @Override public boolean onMenuItemClick(android.view.MenuItem item) {
                switch (item.getItemId()) {
                    case 1: if (chat != null) chat.clear(); return true;
                    case 2: host.onPickModel(); return true;
                    case 3: host.onOpenTerminal(); return true;
                    case 4: if (chat != null) shareChat(chat.storeFile()); return true;
                    case 5: host.onSettings(); return true;
                    case 7: host.onScreenAgent(); return true;
                    case 10: host.onOpenBrowser(); return true;
                    case 11: manualBrowserDialog(); return true;
                    case 8: showHistory(); return true;
                    case 12:
                        try {
                            if (DynamicUi.undo(c)) MainActivity.dynamicUiChanged();
                            else android.widget.Toast.makeText(c, "No UI change to undo", android.widget.Toast.LENGTH_SHORT).show();
                        } catch (Exception e) { android.widget.Toast.makeText(c, R.string.dynamic_ui_save_failed, android.widget.Toast.LENGTH_LONG).show(); }
                        return true;
                    case 9:
                        new android.app.AlertDialog.Builder(c).setMessage(R.string.dynamic_ui_reset_confirm)
                                .setNegativeButton(R.string.cancel, null)
                                .setPositiveButton(R.string.dynamic_ui_reset, (dialog, which) -> {
                                    try { DynamicUi.reset(c); MainActivity.dynamicUiChanged(); }
                                    catch (Exception e) { android.widget.Toast.makeText(c, R.string.dynamic_ui_save_failed, android.widget.Toast.LENGTH_LONG).show(); }
                                }).show();
                        return true;
                    case 6:
                        if (chat != null) new android.app.AlertDialog.Builder(c)
                                .setMessage(R.string.chat_clear_confirm)
                                .setNegativeButton(android.R.string.cancel, null)
                                .setPositiveButton(R.string.chat_clear, new android.content.DialogInterface.OnClickListener() {
                                    @Override public void onClick(android.content.DialogInterface dialog, int which) {
                                        if (chat != null) chat.delete(chat.id());
                                    }
                                }).show();
                        return true;
                    default: return false;
                }
            }
        });
        popup.show();
    }

    /** What the persona row last showed; the row is rebuilt only when the speaker changes. */
    private String personaShown = "";

    /** The personas in a row; the one that speaks stands lit. */
    private void refreshPersonaRow() {
        Context c = getContext();
        String current = Config.persona(c);
        if (personaShown.equals(current) && personaRow.getChildCount() > 0) return;
        personaShown = current;
        personaRow.removeAllViews();
        for (int i = 0; i < Chat.PERSONAS.length; i++) {
            final String id = Chat.PERSONAS[i];
            TextView chip = new TextView(c);
            chip.setText(c.getString(Chat.personaLabelRes(id, false)));
            chip.setTextSize(Ui.LABEL);
            chip.setTypeface(Ui.medium());
            chip.setSingleLine(true);
            chip.setPadding(dp(14), 0, dp(14), 0);
            boolean on = id.equals(current);
            chip.setTextColor(on ? ON_ACCENT : TEXT);
            chip.setBackground(Ui.chip(c, on ? ACCENT : SURFACE_HIGH, 15));
            chip.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    Config.setPersona(getContext(), id);
                    // the who of the replies changes with the speaker
                    onChatChanged();
                    closeMenu();
                }
            });
            pressScale(chip);
            LayoutParams size = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            size.rightMargin = dp(6);
            personaRow.addView(chip, size);
        }
    }

    private static String lastSegment(String path) {
        int i = path.lastIndexOf('/');
        return i >= 0 && i < path.length() - 1 ? path.substring(i + 1) : path;
    }

    /** A small button under the messages: an icon (0 for none), a name, and a mark after it. */
    private TextView chip(String description, int icon, int after) {
        TextView v = button("", description);
        v.setTextSize(Ui.CAPTION);
        v.setTextColor(TEXT);
        v.setMaxWidth(dp(128));
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setPadding(dp(10), 0, dp(8), 0);
        v.setBackground(Ui.chip(getContext(), SURFACE, 15));
        if (icon != 0) Ui.leading(v, icon, ACCENT, 13, 5);
        if (after != 0) Ui.trailing(v, after, MUTED, 12, 4);
        return v;
    }

    /**
     * The menu under the bar: the earlier chats, the settings, the model and the
     * folder, Arena, who speaks, and the mode the chat works in. A tap does the
     * thing and closes the menu.
     */
    private LinearLayout buildMenu() {
        final Context c = getContext();
        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(VERTICAL);
        panel.setPadding(dp(10), dp(2), dp(10), dp(10));
        panel.setVisibility(GONE);

        panel.addView(menuRow(c.getString(R.string.history_title),
                c.getString(R.string.history_title), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        closeMenu();
                        showHistory();
                    }
                }), menuSize(0));
        panel.addView(menuRow(c.getString(R.string.settings),
                c.getString(R.string.settings), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        closeMenu();
                        host.onSettings();
                    }
                }), menuSize(6));
        panel.addView(menuValueRow(c.getString(R.string.model_title),
                c.getString(R.string.model_title), true,
                new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        closeMenu();
                        host.onPickModel();
                    }
                }), menuSize(6));
        panel.addView(menuValueRow(c.getString(R.string.workspace_title),
                c.getString(R.string.workspace_title), false,
                new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        closeMenu();
                        host.onPickWorkspace();
                    }
                }), menuSize(6));
        panel.addView(menuRow(c.getString(R.string.arena_description),
                c.getString(R.string.arena_description), new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        closeMenu();
                        host.onOpenArena();
                    }
                }), menuSize(6));

        // who speaks: the personas, the lit one is the one that speaks
        TextView whoLabel = menuLabel(c.getString(R.string.persona_title));
        whoLabel.setPadding(dp(14), dp(10), dp(14), dp(4));
        panel.addView(whoLabel, menuSize(6));
        personaRow = new LinearLayout(c);
        personaRow.setOrientation(HORIZONTAL);
        android.widget.HorizontalScrollView personaScroll = new android.widget.HorizontalScrollView(c);
        personaScroll.setHorizontalScrollBarEnabled(false);
        personaScroll.setPadding(dp(8), 0, dp(8), 0);
        personaScroll.addView(personaRow);
        panel.addView(personaScroll, menuSize(0));

        // the mode the chat works in: a plain chat, the builder, the agent, the pipeline
        TextView modeLabel = menuLabel(c.getString(R.string.mode_row_title));
        modeLabel.setPadding(dp(14), dp(10), dp(14), dp(4));
        panel.addView(modeLabel, menuSize(6));
        modeRow = new LinearLayout(c);
        modeRow.setOrientation(HORIZONTAL);
        for (String mode : MODES) {
            TextView chip = modeChip(mode);
            LayoutParams size = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            size.rightMargin = dp(6);
            modeRow.addView(chip, size);
        }
        android.widget.HorizontalScrollView modeScroll = new android.widget.HorizontalScrollView(c);
        modeScroll.setHorizontalScrollBarEnabled(false);
        modeScroll.setPadding(dp(8), 0, dp(8), dp(2));
        modeScroll.addView(modeRow);
        panel.addView(modeScroll, menuSize(0));

        refreshChips();
        refreshPersonaRow();
        return panel;
    }

    /** One line of the menu: a word, a tap. */
    private View menuRow(String text, String description, OnClickListener click) {
        TextView r = new TextView(getContext());
        r.setText(text);
        r.setTextColor(TEXT);
        r.setTextSize(15);
        r.setSingleLine(true);
        r.setEllipsize(android.text.TextUtils.TruncateAt.END);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), dp(12), dp(14), dp(12));
        r.setBackground(Ui.card(getContext(), 12));
        r.setContentDescription(description);
        r.setOnClickListener(click);
        pressScale(r);
        return r;
    }

    /** A menu line with a value at its end: the model, the folder. */
    private View menuValueRow(String label, String description, boolean model, OnClickListener click) {
        Context c = getContext();
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(10), dp(14), dp(10));
        row.setBackground(Ui.card(c, 12));
        row.setContentDescription(description);
        row.setOnClickListener(click);
        pressScale(row);
        TextView name = new TextView(c);
        name.setText(label);
        name.setTextColor(TEXT);
        name.setTextSize(15);
        name.setSingleLine(true);
        name.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView value = new TextView(c);
        value.setTextColor(MUTED);
        value.setTextSize(Ui.LABEL);
        value.setSingleLine(true);
        value.setEllipsize(android.text.TextUtils.TruncateAt.END);
        value.setGravity(Gravity.CENTER_VERTICAL);
        if (model) modelChip = value;
        else workspaceChip = value;
        row.addView(value, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /** A full-width size for a line of the menu, with the gap above it. */
    private LayoutParams menuSize(int topMarginDp) {
        LayoutParams size = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        size.topMargin = dp(topMarginDp);
        return size;
    }

    /** A small over-title in the menu, above a row of chips. */
    private TextView menuLabel(String text) {
        TextView l = new TextView(getContext());
        l.setText(text);
        l.setTextColor(MUTED);
        l.setTextSize(Ui.LABEL);
        l.setTypeface(Ui.medium());
        return l;
    }

    /** The menu under the bar opens and closes on the tap of the bar's own hand. */
    private void toggleMenu() {
        menuOpen = !menuOpen;
        menuPanel.setVisibility(menuOpen ? VISIBLE : GONE);
        if (menuOpen) {
            refreshChips();
            refreshPersonaRow();
            refreshModeRow();
        }
    }

    private void closeMenu() {
        menuOpen = false;
        if (menuPanel != null) menuPanel.setVisibility(GONE);
    }

    private static final String[] MODES = {"chat", "builder", "agent", "pipeline"};

    /** The name of a mode, as the row shows it. */
    private static int modeTitle(String mode) {
        switch (mode) {
            case "builder":
                return R.string.mode_builder;
            case "agent":
                return R.string.mode_agent;
            case "pipeline":
                return R.string.mode_pipeline;
            default:
                return R.string.mode_chat;
        }
    }

    /** One mode of the chat: a tap puts the chat in it, and the next message works that way. */
    private TextView modeChip(final String mode) {
        Context c = getContext();
        TextView chip = button(c.getString(modeTitle(mode)),
                c.getString(R.string.mode_pick, c.getString(modeTitle(mode))));
        chip.setTextSize(Ui.CAPTION);
        chip.setTypeface(Ui.medium());
        chip.setPadding(dp(12), 0, dp(12), 0);
        chip.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                Config.setChatMode(c, mode);
                closeMenu();
            }
        });
        pressScale(chip);
        styleModeChip(chip, mode);
        return chip;
    }

    private void styleModeChip(TextView chip, String mode) {
        Context c = getContext();
        boolean on = Config.chatMode(c).equals(mode);
        chip.setTextColor(on ? ACCENT : MUTED);
        chip.setBackground(Ui.chip(c, on ? Theme.accentSoft() : SURFACE_HIGH, 15));
        chip.setContentDescription(c.getString(R.string.mode_pick, c.getString(modeTitle(mode))));
    }

    /** The chosen mode is the bright one; the others wait. */
    private void refreshModeRow() {
        if (modeRow == null) return;
        for (int i = 0; i < modeRow.getChildCount(); i++) {
            styleModeChip((TextView) modeRow.getChildAt(i), MODES[i]);
        }
    }

    String draft() {
        return input.getText().toString();
    }

    /** The ear has opened or closed: the mic says so, and the line's own words move up. */
    void setListening(boolean listening) {
        Context c = getContext();
        voiceMic.setBackground(Ui.pressable(c, listening ? ACCENT : 0x00000000, 21));
        voiceMic.setImageDrawable(Ui.icon(c, R.drawable.ic_mic, listening ? ON_ACCENT : MUTED));
        voiceMic.setContentDescription(c.getString(listening ? R.string.voice_stop : R.string.ask_voice));
        earOpen = listening;
        org.json.JSONObject config = DynamicUi.load(c);
        org.json.JSONObject show = config.optJSONObject("show");
        voiceMic.setVisibility(listening || show == null || show.optBoolean("voice", true) ? VISIBLE : GONE);
        input.setHint(listening ? c.getString(R.string.voice_listening)
                : config.optString("hint", c.getString(R.string.ask_hint)));
        refreshVoiceRow();
        updateMessengerHeader();
    }

    void setHandsFreeWords(String words) {
        if (!earOpen || words == null || words.trim().isEmpty()) { refreshVoiceRow(); return; }
        voiceState.setText(words);
        voiceState.setTextColor(ACCENT);
        voiceState.setVisibility(VISIBLE);
    }

    /** The ear's own line: it says so while it listens or the line speaks, and stays quiet otherwise. */
    private void refreshVoiceRow() {
        voiceOrb.setActive(earOpen || Speak.speaking() || ReplySpeech.active());
        if (ReplySpeech.processing()) {
            voiceState.setText(R.string.reply_voice_preparing);
            voiceState.setTextColor(ACCENT);
            voiceState.setVisibility(VISIBLE);
        } else if (Speak.speaking() || ReplySpeech.active()) {
            voiceState.setText(R.string.voice_speaking);
            voiceState.setTextColor(ACCENT);
            voiceState.setVisibility(VISIBLE);
        } else if (earOpen) {
            voiceState.setText(R.string.voice_listening);
            voiceState.setTextColor(ACCENT);
            voiceState.setVisibility(VISIBLE);
        } else {
            voiceState.setVisibility(GONE);
        }
    }

    /** Puts dictated text in the box, so it can be corrected before sending. */
    void setDraft(String text) {
        input.setText(text);
        input.setSelection(input.length());
        input.requestFocus();
    }

    /**
     * The words the voice kept listening and caught: they go to the box so a
     * misheard word can be fixed, and, the agent not being busy, they are sent.
     */
    void sendSpoken(String text) {
        if (text == null || text.trim().isEmpty()) return;
        String existing = draft().trim();
        if (!existing.isEmpty() || !attached.isEmpty() || chat == null || chat.isBusy()) {
            setDraft(existing.isEmpty() ? text.trim() : existing + " " + text.trim());
            android.widget.Toast.makeText(getContext(), R.string.voice_saved_draft, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        submit(text.trim(), true);
    }

    /** Keep drafts and attachments on the chat where the user put them. */
    private void syncComposerChat() {
        if (chat == null) return;
        String id = chat.id();
        if (!id.equals(composerChatId)) {
            if (!composerChatId.isEmpty()) {
                ComposerState previous = new ComposerState();
                previous.text = input.getText().toString(); previous.files.addAll(attached);
                previous.quoteText = quoteText; previous.quoteAuthor = quoteAuthor;
                composers.put(composerChatId, previous);
                ComposerState next = composers.remove(id);
                input.setText(next == null ? "" : next.text);
                attached.clear();
                if (next != null) attached.addAll(next.files);
                quoteText = next == null ? "" : next.quoteText;
                quoteAuthor = next == null ? "" : next.quoteAuthor;
                showQuote(); showAttached();
            }
            composerChatId = id;
        }
        deliverSharedAttachments();
    }

    void deliverSharedAttachments() {
        if (chat == null || !chat.id().equals(composerChatId)) return;
        for (String path : ShareInbox.take(getContext(), chat.id(), 10 - attached.size())) addAttachment(path);
    }

    private void startQuote(Chat.Message message) {
        if (message == null || message.text.trim().isEmpty()) return;
        quoteText = message.text.trim();
        if (quoteText.length() > 2000) quoteText = quoteText.substring(0, 2000);
        quoteAuthor = message.user ? "You" : "Assistant";
        showQuote(); input.requestFocus();
    }
    private void clearQuote() { quoteText = ""; quoteAuthor = ""; showQuote(); }
    private void showQuote() {
        if (quoteRow == null) return;
        quotePreview.setText(quoteAuthor + "\n" + shown(quoteText));
        quoteRow.setVisibility(quoteText.isEmpty() ? GONE : VISIBLE);
    }
    private TextView quoteBubble(Chat.Message message) {
        TextView view = new TextView(getContext());
        view.setText(message.quoteAuthor + "\n" + shown(message.quoteText));
        view.setTextColor(Theme.text()); view.setTextSize(12); view.setMaxLines(3);
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        view.setPadding(dp(9), dp(7), dp(9), dp(7));
        view.setBackground(Ui.rounded(getContext(), Theme.accentSoft(), 8));
        view.setContentDescription("Reply to " + message.quoteAuthor + ": " + shown(message.quoteText));
        return view;
    }

    /** A file the user picked, already copied to where Ubuntu reads it. It goes with the next message. */
    void addAttachment(String path) {
        if (path == null || path.isEmpty() || attached.contains(path) || attached.size() >= 10) return;
        attached.add(path);
        showAttached();
    }

    private void showAttached() {
        attachRow.removeAllViews();
        for (final String path : attached) {
            String name = path.substring(path.lastIndexOf('/') + 1);
            TextView v = chip(getContext().getString(R.string.attach_remove, name), R.drawable.ic_file, R.drawable.ic_close);
            v.setText(name);
            v.setMaxWidth(dp(190));
            v.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View view) {
                    attached.remove(path);
                    showAttached();
                }
            });
            LayoutParams size = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            size.rightMargin = dp(6);
            attachRow.addView(v, size);
        }
        settle(attachRow, !attached.isEmpty());
    }

    /** "[file: /root/uploads/a.jpg]" in a message is shown as the file's name. */
    static String shown(String text) {
        return text.replaceAll("\\[file: (?:[^\\]\\n]*/)?([^\\]\\n/]+)\\]", "\uD83D\uDCCE $1");
    }

    private void submit(String text) {
        submit(text, false);
    }

    private void submit(String text, boolean spoken) {
        // "awaaz band karo" / "stop speaking": the voice is a voice, not a text;
        // the words stop the reading and never reach the model
        if (stopCommand(text)) {
            Speak.stop();
            refreshVoiceRow();
            input.setText("");
            InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            imm.hideSoftInputFromWindow(getWindowToken(), 0);
            return;
        }
        if (text.trim().isEmpty() && !attached.isEmpty()) text = getContext().getString(R.string.attach_default);
        if (text.trim().isEmpty()) return;
        if (!attached.isEmpty()) {
            // the agent finds the files by these marks (see `termant-kit attach`)
            StringBuilder with = new StringBuilder(text.trim());
            for (String path : attached) with.append("\n[file: ").append(path).append("]");
            text = with.toString();
            attached.clear();
            showAttached();
        }
        input.setText("");
        InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(getWindowToken(), 0);
        if (!quoteText.isEmpty()) {
            String quoted = quoteText, author = quoteAuthor; clearQuote();
            chat.sendQuoted(text, quoted, author, spoken);
        } else if (spoken) chat.sendSpoken(text);
        else chat.send(text);
    }

    /** Whether the whole message is a word to stop the speaking, in any of the languages it comes in. */
    private static boolean stopCommand(String text) {
        if (text == null) return false;
        String t = text.toLowerCase(java.util.Locale.ROOT).trim();
        if (t.length() > 140) return false;
        boolean voiceWord = t.contains("awaaz") || t.contains("aawaz") || t.contains("voice")
                || t.contains("padh") || t.contains("आवाज") || t.contains("आवाज़") || t.contains("बोलना") || t.contains("पढ़ना");
        return voiceWord && (t.contains("band") || t.contains("off") || t.contains("mat sunao")
                || t.contains("stop") || t.contains("chup") || t.contains("mat padh")
                || t.contains("बंद") || t.contains("मत"));
    }

    // ------------------------------------------------------------ the @ offer

    /**
     * If the box, at the cursor, ends in an @token, the skills that fit it rise in
     * a sheet from the bottom edge; when the @ goes, so does the sheet. A pick
     * points the message at the skill with @name, and the agent follows it.
     */
    private void offerSkills() {
        if (chat == null) {
            hideSkillSheet();
            return;
        }
        android.text.Editable e = input.getText();
        int caret = input.getSelectionStart();
        if (caret < 0) caret = e.length();
        int i = caret;
        while (i > 0) {
            char ch = e.charAt(i - 1);
            if (ch == '@') break;
            if (!isSkillNameChar(ch)) break;
            i--;
        }
        if (i == 0 || e.charAt(i - 1) != '@') {
            hideSkillSheet();
            return;
        }
        int at = i - 1;
        // the @ stands alone: at the start of the box, or after a space or a line break
        if (at > 0 && e.charAt(at - 1) != ' ' && e.charAt(at - 1) != '\n') {
            hideSkillSheet();
            return;
        }
        showSkillSheet(at, e.subSequence(i, caret).toString());
    }

    private void showSkillSheet(int at, String token) {
        if (skillSheet != null && skillSheet.isShowing() && skillSheetStart == at) {
            skillSheet.filter(token); // the same @, more letters: refilter, do not rise again
            return;
        }
        if (skillSheetSkipped && skillSheetStart == at) return; // the user took it away for this @
        if (skillSheet != null) skillSheet.dialog.dismiss();
        skillSheetStart = at;
        skillSheetSkipped = false;
        skillSheet = Skills.offer(getContext(), token, new Skills.Pick() {
            @Override
            public void onPick(String name) {
                pickSkill(name);
            }
        });
        skillSheet.dialog.setOnCancelListener(new android.content.DialogInterface.OnCancelListener() {
            @Override
            public void onCancel(android.content.DialogInterface d) {
                skillSheetSkipped = true;
                skillSheet = null;
            }
        });
    }

    private void pickSkill(String name) {
        android.text.Editable e = input.getText();
        int caret = input.getSelectionStart();
        if (caret < 0) caret = e.length();
        int at = skillSheetStart;
        if (at < 0 || at > caret) at = caret;
        // take the sheet away first, so the watcher the edit triggers sees a clean state
        skillSheet = null;
        skillSheetStart = -1;
        skillSheetSkipped = false;
        String insert = "@" + name + " ";
        e.replace(at, caret, insert);
        input.setSelection(at + insert.length());
    }

    private void hideSkillSheet() {
        if (skillSheet != null && skillSheet.isShowing()) skillSheet.dialog.dismiss();
        skillSheet = null;
        skillSheetStart = -1;
        skillSheetSkipped = false;
    }

    private static boolean isSkillNameChar(char ch) {
        return (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') || ch == '-';
    }

    // ------------------------------------------------------------ drawing

    /**
     * The button feels pressed: a small press on touch-down, a small rebound when it lifts.
     * The click itself is untouched (the listener reports nothing to the chain).
     */
    private static void pressScale(final View v) {
        v.setOnTouchListener(new android.view.View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        view.animate().scaleX(0.88f).scaleY(0.88f).setDuration(70).start();
                        return false;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                    case android.view.MotionEvent.ACTION_OUTSIDE:
                        view.animate().scaleX(1f).scaleY(1f).setDuration(200)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f)).start();
                        return false;
                    default:
                        return false;
                }
            }
        });
    }

    /**
     * A strip that fades in as it appears and fades out as it empties: the attached
     * files, the tasks that run behind the chat.
     */
    private void settle(final View v, boolean show) {
        if (show) {
            boolean was = v.getVisibility() == View.VISIBLE;
            if (!was) {
                v.setVisibility(View.VISIBLE);
                v.setAlpha(0f);
                v.setTranslationY(-dp(8));
            } else if (v.getAlpha() >= 1f && v.getTranslationY() == 0f) {
                return; // fully settled already
            }
            v.animate().cancel();
            v.animate().alpha(1f).translationY(0f).setDuration(180)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        } else {
            if (v.getVisibility() != View.VISIBLE) return;
            v.animate().cancel();
            v.animate().alpha(0f).setDuration(120)
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            v.setVisibility(View.GONE);
                            v.setAlpha(1f);
                            v.setTranslationY(0f);
                        }
                    }).start();
        }
    }

    /** The strip of tasks that run behind this chat; empty and gone when none does. */
    private void refreshTasks() {
        if (taskRow == null || chat == null) return;
        List<Conversation> running = chat.tasks();
        boolean same = taskChips.size() == running.size();
        for (Conversation c : running) {
            if (!taskChips.containsKey(c)) {
                same = false;
                break;
            }
        }
        if (same) {
            for (Conversation c : running) taskChips.get(c).setText(chipLine(c));
            return;
        }
        taskRow.removeAllViews();
        taskChips.clear();
        for (Conversation c : running) taskRow.addView(makeTaskChip(c));
        settle(taskScroll, !running.isEmpty());
        tick.removeCallbacks(tickRun);
        if (!running.isEmpty()) tick.postDelayed(tickRun, 1000);
    }

    /** One line that fits a chip: what the task is, and for how long it has run. */
    private String chipLine(Conversation c) {
        String t = c.title();
        if (t.isEmpty()) t = getContext().getString(R.string.task_title);
        if (t.length() > 28) t = t.substring(0, 27) + "\u2026";
        return t + "  \u00b7  " + Working.clock(android.os.SystemClock.elapsedRealtime() - c.startedAt);
    }

    private LinearLayout makeTaskChip(final Conversation c) {
        final Context ctx = getContext();
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Ui.chip(ctx, SURFACE_HIGH, 18));
        LayoutParams chipSize = new LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipSize.rightMargin = dp(6);
        chipSize.bottomMargin = dp(2);
        row.setLayoutParams(chipSize);

        ImageView icon = new ImageView(ctx);
        icon.setImageDrawable(Ui.icon(ctx, Working.iconRes(c.activity()), TEXT));
        row.addView(icon, new LayoutParams(dp(18), dp(18)));

        TextView text = new TextView(ctx);
        text.setText(chipLine(c));
        text.setTextColor(TEXT);
        text.setTextSize(12.5f);
        text.setSingleLine(true);
        text.setEllipsize(android.text.TextUtils.TruncateAt.END);
        text.setGravity(Gravity.CENTER_VERTICAL);
        text.setPadding(dp(6), dp(5), dp(2), dp(5));
        row.addView(text, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        taskChips.put(c, text);

        TextView stop = new TextView(ctx);
        stop.setText("\u2715");
        stop.setTextColor(MUTED);
        stop.setTextSize(12.5f);
        stop.setSingleLine(true);
        stop.setGravity(Gravity.CENTER);
        stop.setPadding(dp(8), dp(2), dp(8), dp(2));
        stop.setClickable(true);
        stop.setFocusable(true);
        stop.setContentDescription(ctx.getString(R.string.task_stop));
        stop.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (chat != null) chat.stopTask(c.id());
            }
        });
        row.addView(stop, new LayoutParams(dp(30), dp(24)));

        String name = c.title().isEmpty() ? ctx.getString(R.string.task_title) : c.title();
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(ctx.getString(R.string.task_running, name,
                Working.clock(android.os.SystemClock.elapsedRealtime() - c.startedAt)));
        row.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (chat != null) chat.open(c.id());
            }
        });
        pressScale(row);
        return row;
    }

    @Override
    public void onChatChanged() {
        if (chat == null) return;
        syncComposerChat();
        refreshTasks();
        refreshChips();
        updateMessengerHeader(); // auto-switch may have moved to another model
        boolean busy = chat.isBusy();
        send.setImageDrawable(Ui.icon(getContext(), busy ? R.drawable.ic_stop : R.drawable.ic_arrow_up, ON_ACCENT));
        send.setContentDescription(getContext().getString(busy ? R.string.chat_stop : R.string.ask_send));

        int last = chat.messages().size() - 1;
        Chat.Message latest = last >= 0 ? chat.messages().get(last) : null;
        if (latest != revealMessage && revealMessage != null) clearReveal();
        if (busy && latest != null && !latest.user && revealMessage != latest) {
            revealMessage = latest;
            reveal = new ReplyWordReveal();
        }
        if (latest == revealMessage && reveal != null) {
            // Failures and approval information must be visible immediately.
            if (latest.failed || !latest.approve.isEmpty()) clearReveal();
            else { reveal.update(latest.text, !busy); scheduleReveal(); }
        }
        // While a reply is being written only its words change, many times a
        // second: put them in the bubble that is there instead of rebuilding
        // the whole list, and follow them only if the reader is at the end.
        String now = shape(busy);
        if (busy && writing != null && now.equals(shape)) {
            boolean atEnd = scroll.getScrollY() + scroll.getHeight() >= list.getBottom() - dp(96);
            writing.setText(format(replyWords(chat.messages().get(last))));
            if (atEnd) {
                scroll.post(new Runnable() {
                    @Override
                    public void run() {
                        scroll.scrollTo(0, Math.max(0, list.getBottom() - scroll.getHeight()));
                    }
                });
            }
            return;
        }
        shape = now;
        writing = null;

        if (chat.messages().isEmpty()) {
            list.removeAllViews();
            rowSigs.clear();
            rowTexts.clear();
            replyControls.clear();
            if (messengerMode) addMessengerEmpty(); else addWelcome();
            return;
        }
        list.setGravity(Gravity.TOP);
        // The rows whose words have not changed are kept, not rebuilt: a new step
        // or a new message costs one row, not the whole list.
        replyControls.keySet().retainAll(chat.messages());
        final List<String> prevSigs = new ArrayList<String>(rowSigs);
        final List<TextView> prevTexts = new ArrayList<TextView>(rowTexts);
        final List<View> prevViews = new ArrayList<View>();
        for (int i = 0; i < list.getChildCount(); i++) prevViews.add(list.getChildAt(i));
        list.removeAllViews();
        rowSigs.clear();
        rowTexts.clear();
        for (int i = 0; i <= last; i++) {
            Chat.Message m = chat.messages().get(i);
            boolean working = busy && i == last;
            String prompt = i > 0 && chat.messages().get(i - 1).user ? chat.messages().get(i - 1).text : "";
            String sig = rowSig(m, working, prompt);
            if (i < prevSigs.size() && sig.equals(prevSigs.get(i)) && i < prevViews.size()) {
                list.addView(prevViews.get(i), new LayoutParams((LayoutParams) prevViews.get(i).getLayoutParams()));
                rowSigs.add(sig);
                rowTexts.add(i < prevTexts.size() ? prevTexts.get(i) : null);
                TextView control = prevViews.get(i).findViewWithTag(m);
                if (control != null) { replyControls.put(m, control); updateReplyControl(m, control); }
            } else if (m.user) {
                addMine(m);
            } else {
                addReply(m, working, prompt);
            }
        }
        // Reused rows must not jump ahead of the view-only reveal on completion.
        if (revealMessage != null && latest == revealMessage && last < rowTexts.size() && rowTexts.get(last) != null)
            rowTexts.get(last).setText(format(replyWords(latest)));
        // The reply being written keeps its text box, so the next words land in place.
        if (busy && !chat.messages().get(last).user) writing = last < rowTexts.size() ? rowTexts.get(last) : null;
        // a row that arrived since the last render comes in: a big rise, a fade,
        // an overshoot, staggered
        int arrived = chat.messages().size() - seenCount;
        if (seenChat == chat && arrived > 0 && list.getChildCount() > 0) {
            int from = (int) Math.max(0, list.getChildCount() - Math.min(arrived, 4));
            for (int i = from; i < list.getChildCount(); i++) {
                View row = list.getChildAt(i);
                row.setAlpha(0f);
                row.setTranslationY(dp(26));
                row.animate().alpha(1f).translationY(0f).setDuration(340)
                        .setStartDelay((long) (i - from) * 90)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.25f)).start();
            }
        }
        seenChat = chat;
        seenCount = chat.messages().size();
        toBottom();
    }

    /**
     * The reader starts at the newest line, so the list falls to its end. The
     * next frame is not the answer: when the chat comes back from a restart the
     * window is still settling (the first layout, the keyboard, the panel's
     * rise), and a fall into a view that is not measured yet goes nowhere — so
     * the fall goes again a little later, when the sizes are sure.
     */
    private void toBottom() {
        for (final long wait : new long[]{0, 250, 600}) {
            scroll.postDelayed(new Runnable() {
                @Override
                public void run() {
                    scroll.fullScroll(View.FOCUS_DOWN);
                }
            }, wait);
        }
        // and once more at the next layout itself: that is the moment the
        // sizes are known, whatever the frame takes
        final android.view.ViewTreeObserver vto = scroll.getViewTreeObserver();
        vto.addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                vto.removeOnGlobalLayoutListener(this);
                scroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    /** Everything about the list except the words of the last reply; the list is rebuilt when this changes. */
    private String shape(boolean busy) {
        int last = chat.messages().size() - 1;
        if (last < 0) return "";
        Chat.Message m = chat.messages().get(last);
        return last + "|" + busy + "|" + ChatBrowser.serial() + "|" + m.user + "|" + m.failed + "|" + m.text.isEmpty() + "|" + m.note
                + "|" + chat.status().isEmpty() + "|" + m.providerIssue + "|" + m.progress + "|" + m.browserCard + "|" + ChatBrowser.active(m) + "|" + ChatBrowser.domain(m) + "|" + ChatBrowser.previewVersion(m) + "|" + m.pictures.size()
                + "|" + Config.persona(getContext())
                + "|" + m.approve.isEmpty() + "|" + (m.ms > 0);
    }

    private void addMessengerEmpty() {
        final Context c = getContext();
        list.setGravity(Gravity.CENTER);
        String name = Config.personaName(c, Config.persona(c));
        TextView note = new TextView(c);
        note.setText("Start a conversation with " + name);
        note.setTextSize(13); note.setTextColor(MUTED); note.setGravity(Gravity.CENTER);
        note.setPadding(dp(14), dp(9), dp(14), dp(9));
        note.setBackground(Ui.rounded(c, Theme.isLight() ? 0xffe9e4d8 : 0xff292d28, 14));
        LayoutParams noteSize = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteSize.gravity = Gravity.CENTER_HORIZONTAL; list.addView(note, noteSize);
        TextView suggestions = new TextView(c);
        suggestions.setText("Suggestions"); suggestions.setTextColor(Theme.isLight() ? 0xff32765a : 0xffc7a75d);
        suggestions.setTextSize(13); suggestions.setGravity(Gravity.CENTER); suggestions.setPadding(dp(12), dp(14), dp(12), dp(12));
        suggestions.setOnClickListener(v -> {
            String[] ideas = getResources().getStringArray(R.array.chat_ideas);
            new android.app.AlertDialog.Builder(c).setTitle("Suggestions").setItems(ideas, (dialog, which) -> {
                if (chat != null && !chat.isBusy()) chat.send(ideas[which]);
            }).setNegativeButton(R.string.cancel, null).show();
        });
        LayoutParams button = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        button.gravity = Gravity.CENTER_HORIZONTAL; list.addView(suggestions, button);
    }

    private void addWelcome() {
        Context c = getContext();
        List<Chat.Summary> earlier = chat.history();
        list.setGravity(earlier.isEmpty() ? Gravity.CENTER_VERTICAL : Gravity.TOP);
        if (earlier.isEmpty()) {
            // first time: the mark of the app, and what this is
            list.addView(Ui.badge(c, R.drawable.ic_sparkle, 52, 26), new LayoutParams(dp(52), dp(52)));
        }
        TextView hello = new TextView(c);
        hello.setText(R.string.chat_welcome);
        hello.setTextColor(TEXT);
        hello.setTextSize(earlier.isEmpty() ? Ui.DISPLAY : 21);
        hello.setTypeface(Typeface.DEFAULT_BOLD);
        hello.setLetterSpacing(-0.01f);
        hello.setPadding(dp(2), dp(earlier.isEmpty() ? 16 : 6), dp(2), 0);
        list.addView(hello);
        if (earlier.isEmpty()) {
            TextView about = new TextView(c);
            about.setText(R.string.chat_welcome_text);
            about.setTextColor(MUTED);
            about.setTextSize(Ui.LABEL);
            about.setLineSpacing(dp(2), 1);
            about.setPadding(dp(2), dp(8), dp(2), 0);
            list.addView(about);
        } else {
            // earlier chats stay within reach when a new one is started
            list.addView(sectionTitle(R.string.history_recent));
            LinearLayout recent = group();
            for (int i = 0; i < earlier.size() && i < 3; i++) {
                if (i > 0) recent.addView(Ui.divider(c), dividerSize(50));
                recent.addView(historyRow(earlier.get(i), null, null));
            }
            list.addView(recent, rowSize());
            if (earlier.size() > 3) {
                TextView all = new TextView(c);
                all.setText(getResources().getString(R.string.history_all, earlier.size()));
                all.setTextColor(ACCENT);
                all.setTextSize(Ui.LABEL);
                all.setTypeface(Ui.medium());
                all.setGravity(Gravity.CENTER_VERTICAL);
                all.setPadding(dp(12), dp(9), dp(8), dp(9));
                all.setBackground(Ui.pressable(c, 0x00000000, Ui.R_ROW));
                Ui.trailing(all, R.drawable.ic_chevron_right, ACCENT, 14, 2);
                all.setOnClickListener(new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showHistory();
                    }
                });
                LayoutParams allSize = new LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                allSize.topMargin = dp(2);
                list.addView(all, allSize);
            }
        }
        list.addView(sectionTitle(R.string.chat_try));
        LinearLayout ideas = new LinearLayout(c);
        ideas.setOrientation(VERTICAL);
        String[] texts = getResources().getStringArray(R.array.chat_ideas);
        for (int i = 0; i < texts.length; i++) {
            final String idea = texts[i];
            LinearLayout row = new LinearLayout(c);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(12), dp(10), dp(12));
            row.setBackground(Ui.pressable(c, SURFACE, 18));
            row.addView(Ui.image(c, IDEA_ICONS[i % IDEA_ICONS.length], ACCENT), new LayoutParams(dp(20), dp(20)));
            TextView words = new TextView(c);
            words.setText(idea);
            words.setTextColor(TEXT);
            words.setTextSize(Ui.LABEL);
            words.setPadding(dp(14), 0, dp(6), 0);
            row.addView(words, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(Ui.image(c, R.drawable.ic_chevron_right, MUTED), new LayoutParams(dp(16), dp(16)));
            row.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (chat != null && !chat.isBusy()) chat.send(idea);
                }
            });
            LayoutParams ideaSize = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            ideaSize.bottomMargin = dp(7);
            ideas.addView(row, ideaSize);
        }
        list.addView(ideas, rowSize());
    }

    private TextView sectionTitle(int text) {
        TextView heading = new TextView(getContext());
        heading.setText(getResources().getString(text).toUpperCase(java.util.Locale.ROOT));
        heading.setTextColor(MUTED);
        heading.setTextSize(11);
        heading.setTypeface(Ui.medium());
        heading.setLetterSpacing(0.08f);
        heading.setPadding(dp(4), dp(22), 0, 0);
        return heading;
    }

    /** A card that holds several rows, one under the other, with hairlines between them. */
    private LinearLayout group() {
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(VERTICAL);
        box.setBackground(Ui.card(getContext(), Ui.R_CARD));
        box.setClipToOutline(true);
        return box;
    }

    private LayoutParams dividerSize(int leftDp) {
        LayoutParams size = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        size.leftMargin = dp(leftDp);
        return size;
    }

    // ------------------------------------------------------------ earlier chats

    private LayoutParams rowSize() {
        LayoutParams size = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        size.topMargin = dp(8);
        return size;
    }

    /**
     * One earlier chat: tap to open it. In the panel with all chats (a dialog
     * and its list given) the row stands alone, shows which chat is open, and
     * has a delete button.
     */
    private View historyRow(final Chat.Summary s, final android.app.Dialog dialog, final LinearLayout rows) {
        final Context c = getContext();
        boolean open = chat != null && s.id.equals(chat.id());
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (dialog == null) {
            row.setPadding(dp(14), dp(11), dp(12), dp(11));
            row.setBackground(Ui.pressable(c, 0x00000000, 0));
        } else {
            row.setPadding(dp(12), dp(9), dp(2), dp(9));
            row.setBackground(Ui.pressable(c, open ? Theme.accentSoft() : 0x00000000, Ui.R_ROW));
        }
        row.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (dialog != null) dialog.dismiss();
                if (chat != null) chat.open(s.id);
            }
        });
        row.addView(Ui.image(c, R.drawable.ic_chat, open && dialog != null ? ACCENT : MUTED),
                new LayoutParams(dp(20), dp(20)));
        LinearLayout text = new LinearLayout(c);
        text.setOrientation(VERTICAL);
        text.setPadding(dp(dialog == null ? 14 : 12), 0, dp(4), 0);
        TextView title = new TextView(c);
        title.setText(s.title.isEmpty() ? c.getString(R.string.history_untitled) : s.title);
        title.setTextColor(TEXT);
        title.setTextSize(Ui.LABEL);
        title.setMaxLines(dialog == null ? 1 : 2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        text.addView(title);
        TextView when = new TextView(c);
        when.setText(ago(c, s.updated));
        when.setTextColor(MUTED);
        when.setTextSize(Ui.CAPTION);
        when.setPadding(0, dp(1), 0, 0);
        text.addView(when);
        row.addView(text, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (dialog != null) {
            ImageView share = Ui.iconButton(c, R.drawable.ic_share, c.getString(R.string.history_share), MUTED, 40, 18);
            share.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    shareChat(chat.archiveFile(s.id));
                }
            });
            row.addView(share, new LayoutParams(dp(40), dp(40)));
            ImageView delete = Ui.iconButton(c, R.drawable.ic_trash, c.getString(R.string.history_delete), MUTED, 40, 18);
            delete.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (chat != null) chat.delete(s.id);
                    fillHistory(rows, dialog);
                }
            });
            row.addView(delete, new LayoutParams(dp(40), dp(40)));
        } else {
            row.addView(Ui.image(c, R.drawable.ic_chevron_right, MUTED), new LayoutParams(dp(16), dp(16)));
        }
        return row;
    }

    /** All earlier chats, in a panel that slides in from the left edge. */
    void showHistory() {
        if (chat == null) return;
        Context c = getContext();
        final android.app.Dialog dialog = new android.app.Dialog(c,
                Theme.isLight() ? R.style.Drawer_Light : R.style.Drawer);

        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(VERTICAL);
        // Keep the search field from taking focus until the user selects it.
        panel.setFocusableInTouchMode(true);
        panel.requestFocus();
        android.graphics.drawable.GradientDrawable back = new android.graphics.drawable.GradientDrawable();
        back.setColor(BG);
        float r = dp(22);
        back.setCornerRadii(new float[]{0, 0, r, r, r, r, 0, 0});
        panel.setBackground(back);

        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(20), dp(14), dp(8), dp(8));
        TextView title = new TextView(c);
        title.setText(R.string.history_title);
        title.setTextColor(TEXT);
        title.setTextSize(Ui.TITLE);
        title.setTypeface(Ui.medium());
        head.addView(title, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageView close = Ui.iconButton(c, R.drawable.ic_close, c.getString(R.string.close), MUTED, 40, 20);
        close.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        head.addView(close, new LayoutParams(dp(40), dp(40)));
        panel.addView(head);

        // The words of any chat, not only the newest: search, and the current chat's
        // own share button.
        LinearLayout findBar = new LinearLayout(c);
        findBar.setOrientation(HORIZONTAL);
        findBar.setGravity(Gravity.CENTER_VERTICAL);
        findBar.setPadding(dp(14), dp(2), dp(14), dp(4));
        findBar.addView(Ui.image(c, R.drawable.ic_search, MUTED), new LayoutParams(dp(18), dp(18)));
        final EditText find = new EditText(c);
        find.setHint(c.getString(R.string.history_search_hint));
        find.setSingleLine(true);
        find.setTextColor(TEXT);
        find.setHintTextColor(MUTED);
        find.setTextSize(Ui.LABEL);
        find.setBackground(null);
        find.setPadding(dp(8), dp(6), dp(8), dp(6));
        find.setContentDescription(c.getString(R.string.history_search));
        find.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                find.requestFocus();
                InputMethodManager imm = (InputMethodManager) c.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(find, InputMethodManager.SHOW_IMPLICIT);
            }
        });
        findBar.addView(find, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        panel.addView(findBar);
        TextView fresh = (TextView) menuRow(c.getString(R.string.chat_new), c.getString(R.string.chat_new_description),
                new OnClickListener() {
                    @Override public void onClick(View v) {
                        dialog.dismiss();
                        if (chat != null) chat.clear();
                    }
                });
        fresh.setGravity(Gravity.CENTER);
        fresh.setTextColor(ON_ACCENT);
        fresh.setBackground(Ui.pressable(c, ACCENT, 20));
        LayoutParams freshSize = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        freshSize.setMargins(dp(14), dp(8), dp(14), dp(12));
        panel.addView(fresh, freshSize);
        if (chat.currentHasMessages()) {
            LinearLayout shareThis = new LinearLayout(c);
            shareThis.setGravity(Gravity.CENTER_VERTICAL);
            shareThis.setPadding(dp(14), dp(2), dp(6), dp(4));
            shareThis.setBackground(Ui.pressable(c, 0x00000000, 0));
            shareThis.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    shareChat(chat.storeFile());
                }
            });
            shareThis.addView(Ui.image(c, R.drawable.ic_share, MUTED), new LayoutParams(dp(18), dp(18)));
            TextView shareText = new TextView(c);
            shareText.setText(c.getString(R.string.history_share_this));
            shareText.setTextColor(TEXT);
            shareText.setTextSize(Ui.LABEL);
            shareText.setPadding(dp(10), dp(4), 0, dp(4));
            shareThis.addView(shareText, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            panel.addView(shareThis);
        }

        LinearLayout rows = new LinearLayout(c);
        rows.setOrientation(VERTICAL);
        rows.setPadding(dp(8), 0, dp(8), dp(12));
        ScrollView scroller = new ScrollView(c);
        scroller.addView(rows);
        panel.addView(scroller, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        // Actions stay pinned for long histories; the search gets the space
        // while the keyboard is open. Window-visible-display metrics can stay
        // unchanged for a resized Dialog, so compare its actual layout height.
        final LinearLayout footer = new LinearLayout(c);
        footer.setOrientation(VERTICAL);
        panel.addView(footer);
        final LinearLayout drawerPanel = panel;
        final int[] fullHeight = {0};
        final boolean[] keyboardSeen = {false};
        find.setOnFocusChangeListener(new OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean hasFocus) {
                if (hasFocus) {
                    keyboardSeen[0] = false;
                    footer.setVisibility(View.GONE);
                } else {
                    footer.setVisibility(View.VISIBLE);
                }
            }
        });
        panel.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                int height = drawerPanel.getHeight();
                if (height <= 0) return;
                if (height > fullHeight[0]) fullHeight[0] = height;
                boolean keyboardVisible = fullHeight[0] - height > dp(120);
                if (find.hasFocus()) {
                    if (keyboardVisible) keyboardSeen[0] = true;
                    else if (keyboardSeen[0]) {
                        keyboardSeen[0] = false;
                        find.clearFocus();
                        drawerPanel.requestFocus();
                    }
                }
            }
        });
        footer.addView(menuRow(c.getString(R.string.chat_terminal), c.getString(R.string.chat_terminal_description),
                new OnClickListener() { @Override public void onClick(View v) {
                    dialog.dismiss(); host.onOpenTerminal();
                }}));
        footer.addView(menuRow(c.getString(R.string.api_models_title), c.getString(R.string.api_models_title),
                new OnClickListener() { @Override public void onClick(View v) {
                    dialog.dismiss(); host.onPickModel();
                }}));
        footer.addView(menuRow(c.getString(R.string.settings), c.getString(R.string.settings),
                new OnClickListener() { @Override public void onClick(View v) {
                    dialog.dismiss(); host.onSettings();
                }}));
        footer.addView(menuRow(c.getString(R.string.chat_options), c.getString(R.string.chat_options),
                new OnClickListener() { @Override public void onClick(View v) {
                    dialog.dismiss(); toggleMenu();
                }}));
        find.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence t, int a, int b, int n) {
            }

            @Override
            public void onTextChanged(CharSequence t, int a, int b, int n) {
                fillHistory(rows, dialog, t.toString());
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
            }
        });
        fillHistory(rows, dialog);

        dialog.setContentView(panel);
        dialog.setCanceledOnTouchOutside(true);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            int screen = getResources().getDisplayMetrics().widthPixels;
            window.setGravity(Gravity.START | Gravity.TOP);
            window.setLayout(Math.min(dp(320), Math.round(screen * 0.86f)), ViewGroup.LayoutParams.MATCH_PARENT);
            window.setDimAmount(0.5f);
        }
        dialog.show();
    }

    private void fillHistory(LinearLayout rows, android.app.Dialog dialog) {
        fillHistory(rows, dialog, null);
    }

    /** The list, or the finds when the search box has words in it. */
    private void fillHistory(LinearLayout rows, android.app.Dialog dialog, String query) {
        Context c = getContext();
        rows.removeAllViews();
        if (chat == null) return;
        String q = query == null ? "" : query.trim();
        if (q.length() >= 2) {
            List<Chat.Hit> hits = chat.searchHistory(q);
            if (hits.isEmpty()) {
                TextView none = new TextView(c);
                none.setText(c.getString(R.string.history_no_results, q));
                none.setTextColor(MUTED);
                none.setTextSize(Ui.LABEL);
                none.setPadding(dp(12), dp(12), dp(12), dp(12));
                rows.addView(none);
                return;
            }
            for (Chat.Hit h : hits) {
                LayoutParams size = new LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                size.topMargin = dp(2);
                rows.addView(searchRow(h, dialog), size);
            }
            return;
        }
        List<Chat.Summary> all = chat.history();
        if (all.isEmpty()) {
            TextView none = new TextView(c);
            none.setText(R.string.history_none);
            none.setTextColor(MUTED);
            none.setTextSize(Ui.LABEL);
            none.setPadding(dp(12), dp(12), dp(12), dp(12));
            rows.addView(none);
        }
        for (Chat.Summary s : all) {
            LayoutParams size = new LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            size.topMargin = dp(2);
            rows.addView(historyRow(s, dialog, rows), size);
        }
    }

    /** One line of the search finds: the chat, and the words that were found in it. */
    private View searchRow(final Chat.Hit h, final android.app.Dialog dialog) {
        final Context c = getContext();
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(9), dp(2), dp(9));
        row.setBackground(Ui.pressable(c, 0x00000000, Ui.R_ROW));
        row.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
                if (chat != null) chat.open(h.id);
            }
        });
        LinearLayout text = new LinearLayout(c);
        text.setOrientation(VERTICAL);
        text.setPadding(dp(12), 0, dp(4), 0);
        TextView title = new TextView(c);
        title.setText(h.title.isEmpty() ? c.getString(R.string.history_untitled) : h.title);
        title.setTextColor(TEXT);
        title.setTextSize(Ui.LABEL);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        text.addView(title);
        TextView snippet = new TextView(c);
        snippet.setText(h.snippet);
        snippet.setTextColor(MUTED);
        snippet.setTextSize(Ui.CAPTION);
        snippet.setMaxLines(2);
        snippet.setEllipsize(android.text.TextUtils.TruncateAt.END);
        snippet.setPadding(0, dp(1), 0, 0);
        text.addView(snippet);
        row.addView(text, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(Ui.image(c, R.drawable.ic_chevron_right, MUTED), new LayoutParams(dp(16), dp(16)));
        return row;
    }

    /** The chat goes out of the app as a Markdown note, to the chooser's friends. */
    private void shareChat(java.io.File f) {
        Context c = getContext();
        String note = Chat.markdownOf(f);
        if (note.isEmpty()) {
            android.widget.Toast.makeText(c, R.string.history_share_failed, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        android.content.Intent send = new android.content.Intent(android.content.Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(android.content.Intent.EXTRA_TEXT, note);
        send.putExtra(android.content.Intent.EXTRA_SUBJECT, c.getString(R.string.app_name));
        c.startActivity(android.content.Intent.createChooser(send, c.getString(R.string.history_share)));
    }

    /** A missing legacy timestamp stays missing; it is never guessed from file dates. */
    private String dateLabel(Chat.Message m) {
        if (chat == null || m.createdAt <= 0) return "";
        int index = chat.messages().indexOf(m);
        if (index < 0) return "";
        long previous = index == 0 ? 0 : chat.messages().get(index - 1).createdAt;
        if (previous > 0 && MessageDates.sameDay(previous, m.createdAt)) return "";
        String label = MessageDates.label(m.createdAt, System.currentTimeMillis());
        if ("Today".equals(label)) return getContext().getString(R.string.message_date_today);
        if ("Yesterday".equals(label)) return getContext().getString(R.string.message_date_yesterday);
        return label;
    }

    private TextView datePill(String label) {
        TextView day = new TextView(getContext());
        day.setText(label); day.setTextSize(11); day.setTextColor(MUTED); day.setGravity(Gravity.CENTER);
        day.setPadding(dp(12), dp(5), dp(12), dp(5));
        day.setBackground(Ui.rounded(getContext(), Theme.isLight() ? 0xffe7e2d7 : 0xff30342e, 12));
        day.setContentDescription("Date: " + label);
        return day;
    }

    private TextView messageTime(Chat.Message m) {
        TextView time = new TextView(getContext());
        time.setText(android.text.format.DateFormat.getTimeFormat(getContext()).format(new java.util.Date(m.createdAt)));
        time.setTextSize(10); time.setTextColor(MUTED); time.setGravity(Gravity.END);
        time.setContentDescription("Message time " + time.getText());
        return time;
    }

    private void addMine(Chat.Message m) {
        list.setGravity(Gravity.TOP);
        TextView text = new TextView(getContext());
        text.setText(shown(m.text));
        text.setTextColor(Theme.isLight() ? 0xff192a21 : 0xffe9edef);
        text.setTextSize(dynamicBodySize);
        text.setLineSpacing(dp(2), 1);
        text.setTextIsSelectable(true);
        android.graphics.drawable.GradientDrawable back = new android.graphics.drawable.GradientDrawable();
        back.setColor(dynamicBubbleColor);
        float r = dp(dynamicBubbleRadius), tip = dp(Math.min(6, dynamicBubbleRadius));
        back.setCornerRadii(dynamicBubbleLeft ? new float[]{r, r, r, r, r, r, tip, tip}
                : new float[]{r, r, r, r, tip, tip, r, r});
        if (!messengerMode) {
            text.setPadding(dp(14), dp(9), dp(14), dp(10));
            text.setBackground(back);
            LayoutParams size = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            size.gravity = dynamicBubbleLeft ? Gravity.START : Gravity.END;
            size.topMargin = dp(dynamicCompact ? 8 : 18);
            if (dynamicBubbleLeft) size.rightMargin = dp(48); else size.leftMargin = dp(48);
            list.addView(text, size);
        } else {
            LinearLayout row = new LinearLayout(getContext()); row.setOrientation(VERTICAL);
            String day = dateLabel(m);
            if (!day.isEmpty()) {
                LayoutParams daySize = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                daySize.gravity = Gravity.CENTER_HORIZONTAL; daySize.bottomMargin = dp(10);
                row.addView(datePill(day), daySize);
            }
            LinearLayout bubble = new LinearLayout(getContext()); bubble.setOrientation(VERTICAL);
            bubble.setPadding(dp(14), dp(9), dp(14), dp(7)); bubble.setBackground(back);
            if (!m.quoteText.isEmpty()) bubble.addView(quoteBubble(m));
            bubble.addView(text);
            if (m.createdAt > 0) bubble.addView(messageTime(m));
            LayoutParams bubbleSize = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bubbleSize.gravity = dynamicBubbleLeft ? Gravity.START : Gravity.END;
            if (dynamicBubbleLeft) bubbleSize.rightMargin = dp(48); else bubbleSize.leftMargin = dp(48);
            row.addView(bubble, bubbleSize);
            LayoutParams rowSize = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowSize.topMargin = dp(dynamicCompact ? 6 : 10); list.addView(row, rowSize);
        }
        text.setOnLongClickListener(v -> { startQuote(m); return true; });
        rowSigs.add(rowSig(m, false, ""));
        rowTexts.add(text);
    }

    /** An answer and its separate actions, progress and approval controls. */
    private void addReply(Chat.Message m, boolean working, String prompt) {
        Context c = getContext();
        LinearLayout bubble = new LinearLayout(c);
        bubble.setOrientation(VERTICAL);
        bubble.setPadding(dp(2), 0, dp(2), 0);
        if (messengerMode) {
            String day = dateLabel(m);
            if (!day.isEmpty()) {
                LayoutParams daySize = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                daySize.gravity = Gravity.CENTER_HORIZONTAL; daySize.bottomMargin = dp(10);
                bubble.addView(datePill(day), daySize);
            }
        }

        // who speaks; when nobody asked, that the agent wrote this of its own accord
        TextView who = new TextView(c);
        who.setText(m.first ? c.getString(R.string.care_own)
                : Config.personaName(c, m.persona == null ? Config.persona(c) : m.persona));
        who.setTextColor(m.first ? ACCENT : MUTED);
        who.setTextSize(Ui.CAPTION);
        who.setTypeface(Ui.medium());
        who.setGravity(Gravity.CENTER_VERTICAL);
        who.setPadding(0, 0, 0, dp(6));
        Ui.leading(who, m.first ? R.drawable.ic_heart : R.drawable.ic_sparkle, ACCENT, 13, 6);
        if (!messengerMode || m.first) bubble.addView(who);

        if (m.browserCard) {
            BrowserCardView browser = new BrowserCardView(c, m);
            LayoutParams size = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            size.bottomMargin = dp(8); bubble.addView(browser, size);
        }
        // Work remains in the task record and the single live status below;
        // do not repeat or read activity labels above the answer.
        // Tool commands and their output stay in the task record, not in the chat bubble.
        TextView text = null;
        if (!m.text.isEmpty() && !m.browserCard) {
            text = new TextView(c);
            text.setText(format(replyWords(m)));
            text.setTextColor(m.failed ? ERROR : TEXT);
            text.setTextSize(dynamicBodySize);
            text.setLineSpacing(dp(3), 1);
            text.setTextIsSelectable(true);
            // The reply is a soft message bubble; actions and approvals remain separate.
            text.setPadding(dp(14), dp(11), dp(14), dp(11));
            text.setBackground(Ui.rounded(c, SURFACE, 14));
            text.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * .80f));
            text.setOnLongClickListener(v -> { if (!working) startQuote(m); return true; });
            bubble.addView(text, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (working) writing = text;
        }
        if (messengerMode && m.createdAt > 0 && !m.text.isEmpty()) {
            TextView time = messageTime(m);
            time.setPadding(dp(8), dp(3), 0, 0);
            bubble.addView(time, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        if (!working && "privacy".equals(m.providerIssue)) {
            TextView privacy = pictureButton(c.getString(R.string.openrouter_privacy_button));
            privacy.setOnClickListener(v -> {
                try {
                    c.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse("https://openrouter.ai/settings/privacy")));
                } catch (android.content.ActivityNotFoundException e) {
                    android.widget.Toast.makeText(c, R.string.openrouter_browser_missing, android.widget.Toast.LENGTH_LONG).show();
                }
            });
            bubble.addView(privacy, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        }
        // a command that destroys things waits here for the tap: Deny or Allow
        if (!m.approve.isEmpty() && !working) addApproval(bubble, m);
        // pictures the agent drew for this reply (`draw`)
        for (String picture : m.pictures) addPicture(bubble, picture, !m.text.isEmpty() || !m.steps.isEmpty());
        if (!m.note.isEmpty()) {
            TextView note = new TextView(c);
            note.setText(m.note);
            note.setTextColor(MUTED);
            note.setTextSize(Ui.CAPTION);
            note.setGravity(Gravity.CENTER_VERTICAL);
            Ui.leading(note, R.drawable.ic_refresh, MUTED, 12, 6);
            if (m.note.startsWith(Chat.UNDO_SIGN)) {
                // the files this reply changed can be put back: a tap does it
                note.setTextColor(ACCENT);
                note.setContentDescription(c.getString(R.string.undo_changes));
                note.setOnClickListener(new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (chat != null && !chat.isBusy()) chat.send("undo");
                    }
                });
            }
            if (!m.text.isEmpty() || !m.steps.isEmpty() || !m.pictures.isEmpty()) note.setPadding(0, dp(8), 0, 0);
            bubble.addView(note);
        }
        // under the finished answer: how long it took
        if (!working && m.ms > 0) {
            TextView done = new TextView(c);
            done.setText(c.getString(R.string.done_in, seconds(m.ms)));
            done.setTextColor(MUTED);
            done.setTextSize(Ui.CAPTION);
            done.setTypeface(Ui.medium());
            done.setGravity(Gravity.CENTER_VERTICAL);
            done.setPadding(0, dp(10), 0, 0);
            Ui.leading(done, R.drawable.ic_check, ACCENT, 13, 6);
            bubble.addView(done);
        }
        if (working) {
            Working state = new Working(c, chat, density);
            LayoutParams stateSize = new LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (!m.text.isEmpty() || !m.note.isEmpty() || !m.steps.isEmpty()) stateSize.topMargin = dp(10);
            bubble.addView(state, stateSize);
        }
        // under the finished reply: listen to it in the phone's voice, and
        // the same question to the arena — the words go to the clipboard first
        if (!working) {
            LinearLayout actions = new LinearLayout(c);
            actions.setOrientation(HORIZONTAL);
            actions.setGravity(Gravity.CENTER_VERTICAL);
            if (!m.text.isEmpty() && !m.browserCard) {
                TextView reply = chip("Reply", R.drawable.ic_back, 0);
                reply.setContentDescription("Reply to message");
                reply.setOnClickListener(v -> startQuote(m));
                LayoutParams replySize = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
                replySize.rightMargin = dp(6); actions.addView(reply, replySize);
            }
            if (!m.failed && !m.text.isEmpty()) {
                TextView listen = chip(c.getString(R.string.speak_listen), R.drawable.ic_volume, 0);
                listen.setText(c.getString(R.string.speak_listen));
                final String words = m.text;
                listen.setOnClickListener(new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        ReplySpeech.State state = ReplySpeech.state(m);
                        if (state == ReplySpeech.State.PROCESSING) ReplySpeech.stop();
                        else if (state == ReplySpeech.State.PLAYING || state == ReplySpeech.State.PAUSED) ReplySpeech.toggle(m);
                        else {
                            Runnable play = () -> {
                                if (words.length() > 4000) android.widget.Toast.makeText(c, R.string.reply_voice_long, android.widget.Toast.LENGTH_LONG).show();
                                ReplySpeech.start(c, m, words, Config.persona(c));
                            };
                            if (OfflineReplyModel.present(c)) play.run();
                            else offerOfflineReply(c, play);
                        }
                    }
                });
                pressScale(listen);
                LayoutParams listenSize = new LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
                listenSize.rightMargin = dp(6);
                actions.addView(listen, listenSize);
            }
            if (!prompt.isEmpty()) {
                TextView compare = chip(c.getString(R.string.compare_arena), R.drawable.ic_external, 0);
                compare.setText(c.getString(R.string.compare_arena));
                compare.setTag("reply-compare");
                final String p = prompt;
                compare.setOnClickListener(new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        copyToClipboard(p);
                        ChatView.this.host.onOpenArena();
                    }
                });
                pressScale(compare);
                actions.addView(compare, new LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));
            }
            if (!m.failed && !m.text.isEmpty()) {
                View spacer = new View(c);
                actions.addView(spacer, new LayoutParams(0, 1, 1));
                TextView control = chip("", R.drawable.ic_pause, 0);
                control.setMaxWidth(dp(190));
                control.setTag(m);
                control.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) {
                    ReplySpeech.toggle(m);
                }});
                actions.addView(control, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));
                replyControls.put(m, control);
                updateReplyControl(m, control);
            }
            if (actions.getChildCount() > 0) {
                LayoutParams actionsSize = new LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (!m.text.isEmpty() || !m.steps.isEmpty() || !m.pictures.isEmpty() || !m.note.isEmpty()) {
                    actionsSize.topMargin = dp(10);
                }
                bubble.addView(actions, actionsSize);
            }
        }
        // as wide as the page: the words then wrap at the page's edge, whatever else the answer shows
        LayoutParams size = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        size.topMargin = dp(dynamicCompact ? 8 : 18);
        size.rightMargin = dp(8);
        list.addView(bubble, size);
        rowSigs.add(rowSig(m, working, prompt));
        rowTexts.add(text);
        refreshVoiceRow();
    }

    /** Offer an explicit download on Listen; no hidden settings or background download. */
    private void offerOfflineReply(Context c, Runnable playCurrent) {
        if (OfflineReplyModel.downloading()) {
            new android.app.AlertDialog.Builder(c)
                    .setTitle(R.string.reply_offline_title)
                    .setMessage(c.getString(R.string.reply_offline_progress, OfflineReplyModel.percent()))
                    .setPositiveButton(R.string.reply_offline_current, (d, w) -> playCurrent.run())
                    .setNegativeButton(R.string.reply_offline_cancel_download, (d, w) -> OfflineReplyModel.cancel())
                    .setNeutralButton(android.R.string.cancel, null).show();
            return;
        }
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(c)
                .setTitle(R.string.reply_offline_title)
                .setMessage(R.string.reply_offline_explain)
                .setPositiveButton(R.string.reply_offline_accept, (d, w) -> {
                    OfflineReplyModel.download(c);
                    android.widget.Toast.makeText(c, R.string.reply_offline_started, android.widget.Toast.LENGTH_LONG).show();
                })
                .setNegativeButton(R.string.reply_offline_current, (d, w) -> playCurrent.run())
                .setNeutralButton(R.string.reply_offline_license, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL)
                .setOnClickListener(v -> showOfflineReplyLicense(c)));
        dialog.show();
    }

    private void showOfflineReplyLicense(Context c) {
        try (java.io.InputStream in = c.getAssets().open("supertonic-3-license.txt");
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096]; int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            new android.app.AlertDialog.Builder(c).setTitle(R.string.reply_offline_license)
                    .setMessage(new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8))
                    .setPositiveButton(android.R.string.ok, null).show();
        } catch (java.io.IOException e) {
            android.widget.Toast.makeText(c, R.string.reply_offline_license_error, android.widget.Toast.LENGTH_LONG).show();
        }
    }

    @Override public void replySpeechChanged(String error) {
        for (java.util.Map.Entry<Chat.Message, TextView> e : replyControls.entrySet())
            updateReplyControl(e.getKey(), e.getValue());
        refreshVoiceRow();
        if (error != null && chat != null)
            android.widget.Toast.makeText(getContext(), "phone_voice".equals(error)
                    ? R.string.reply_voice_phone : "offline_fallback".equals(error)
                    ? R.string.reply_offline_fallback : R.string.reply_voice_failed, android.widget.Toast.LENGTH_LONG).show();
    }

    private void updateReplyControl(Chat.Message m, TextView control) {
        ReplySpeech.State state = ReplySpeech.state(m);
        View parent = control.getParent() instanceof View ? (View) control.getParent() : null;
        View compare = parent == null ? null : parent.findViewWithTag("reply-compare");
        if (compare != null) compare.setVisibility(state == ReplySpeech.State.IDLE ? VISIBLE : GONE);
        if (state == ReplySpeech.State.IDLE) { control.setVisibility(GONE); return; }
        control.setVisibility(VISIBLE);
        boolean loading = state == ReplySpeech.State.PROCESSING;
        boolean paused = state == ReplySpeech.State.PAUSED;
        int label = loading ? R.string.reply_voice_preparing : paused ? R.string.reply_voice_play : R.string.reply_voice_pause;
        control.setText(label);
        control.setContentDescription(getContext().getString(label));
        control.setEnabled(!loading);
        Ui.leading(control, loading ? R.drawable.ic_refresh : paused ? R.drawable.ic_play : R.drawable.ic_pause, MUTED, 14, 6);
    }

    /** The question, to the clipboard, for wherever the phone is about to go. */
    private void copyToClipboard(String text) {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getContext().getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("arena", text));
        } catch (Exception e) {
            // the clipboard is not the arena; the arena opens anyway
        }
    }

    /** Pictures already read from their files; the list is rebuilt often and must not read them again each time. */
    private static final android.util.LruCache<String, android.graphics.Bitmap> PICTURES =
            new android.util.LruCache<String, android.graphics.Bitmap>(24 * 1024 * 1024) {
                @Override
                protected int sizeOf(String key, android.graphics.Bitmap value) {
                    return value.getByteCount();
                }
            };

    /** The picture in this file, made smaller when it is far larger than the screen; null when it cannot be read. */
    static android.graphics.Bitmap picture(java.io.File file) {
        String key = file.getPath() + "|" + file.length() + "|" + file.lastModified();
        android.graphics.Bitmap have = PICTURES.get(key);
        if (have != null) return have;
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(file.getPath(), o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / sample > 1600) sample *= 2;
            o = new android.graphics.BitmapFactory.Options();
            o.inSampleSize = sample;
            android.graphics.Bitmap read = android.graphics.BitmapFactory.decodeFile(file.getPath(), o);
            if (read != null) PICTURES.put(key, read);
            return read;
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    private void addPicture(LinearLayout bubble, final String picture, boolean gapAbove) {
        final Context c = getContext();
        final java.io.File file = Chat.Message.pictureFile(c, picture);
        android.graphics.Bitmap bitmap = file.isFile() ? picture(file) : null;
        if (bitmap == null) {
            // the file was deleted since, or is not a picture after all
            TextView gone = new TextView(c);
            gone.setText(c.getString(R.string.picture_gone, file.getName()));
            gone.setTextColor(MUTED);
            gone.setTextSize(Ui.CAPTION);
            if (gapAbove) gone.setPadding(0, dp(8), 0, 0);
            bubble.addView(gone);
            return;
        }
        ImageView view = new ImageView(c);
        view.setImageBitmap(bitmap);
        view.setAdjustViewBounds(true);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setContentDescription(c.getString(R.string.picture_drawn, file.getName()));
        view.setBackground(rounded(SURFACE, 14));
        view.setClipToOutline(true);
        view.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                showPicture(file, Chat.Message.pictureAddress(picture));
            }
        });
        // as wide as the page allows, never wider than the picture itself looks sharp
        int page = getResources().getDisplayMetrics().widthPixels - dp(44);
        int width = Math.min(page, dp(340));
        int height = Math.round(width * (bitmap.getHeight() / (float) bitmap.getWidth()));
        int most = dp(420);
        if (height > most) {
            width = Math.round(width * (most / (float) height));
            height = most;
        }
        LayoutParams size = new LayoutParams(width, height);
        if (gapAbove) size.topMargin = dp(10);
        bubble.addView(view, size);
    }

    /** The picture over the whole screen, with "open in the gallery" and "share" when the gallery has a copy. */
    private void showPicture(final java.io.File file, final String address) {
        final Context c = getContext();
        android.graphics.Bitmap bitmap = picture(file);
        if (bitmap == null) return;
        final android.app.Dialog dialog = new android.app.Dialog(c, android.R.style.Theme_Black_NoTitleBar);
        LinearLayout page = new LinearLayout(c);
        page.setOrientation(VERTICAL);
        page.setBackgroundColor(0xff000000);
        ImageView view = new ImageView(c);
        view.setImageBitmap(bitmap);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setContentDescription(c.getString(R.string.picture_drawn, file.getName()));
        view.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        page.addView(view, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        TextView where = new TextView(c);
        where.setText(address.isEmpty() ? c.getString(R.string.picture_in_ubuntu, "~/pictures/" + file.getName())
                : c.getString(R.string.picture_in_gallery, "Pictures/" + Gallery.FOLDER));
        where.setTextColor(0xffb8b8b8);
        where.setTextSize(Ui.CAPTION);
        where.setGravity(Gravity.CENTER);
        where.setPadding(dp(16), dp(10), dp(16), dp(6));
        page.addView(where);

        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(12), dp(4), dp(12), dp(16));
        if (!address.isEmpty()) {
            final android.net.Uri uri = android.net.Uri.parse(address);
            TextView open = pictureButton(c.getString(R.string.picture_open));
            open.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    try {
                        c.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW)
                                .setDataAndType(uri, "image/*")
                                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION));
                    } catch (Exception e) {
                        android.util.Log.w("Termant", "picture: cannot open " + uri, e);
                        android.widget.Toast.makeText(c, R.string.picture_no_app, android.widget.Toast.LENGTH_LONG).show();
                    }
                }
            });
            row.addView(open, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
            TextView share = pictureButton(c.getString(R.string.picture_share));
            share.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    try {
                        android.content.Intent send = new android.content.Intent(android.content.Intent.ACTION_SEND)
                                .setType("image/*").putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        send.setClipData(android.content.ClipData.newRawUri("", uri));
                        c.startActivity(android.content.Intent.createChooser(send, c.getString(R.string.picture_share)));
                    } catch (Exception e) {
                        android.util.Log.w("Termant", "picture: cannot share " + uri, e);
                        android.widget.Toast.makeText(c, R.string.picture_no_app, android.widget.Toast.LENGTH_LONG).show();
                    }
                }
            });
            LayoutParams shareSize = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
            shareSize.leftMargin = dp(10);
            row.addView(share, shareSize);
        }
        TextView close = pictureButton(c.getString(R.string.close));
        close.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        LayoutParams closeSize = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
        if (!address.isEmpty()) closeSize.leftMargin = dp(10);
        row.addView(close, closeSize);
        page.addView(row);
        dialog.setContentView(page);
        dialog.show();
    }

    private TextView pictureButton(String text) {
        TextView v = new TextView(getContext());
        v.setText(text);
        v.setGravity(Gravity.CENTER);
        v.setTextColor(0xffffffff);
        v.setTextSize(Ui.LABEL);
        v.setTypeface(Ui.medium());
        v.setSingleLine(true);
        v.setClickable(true);
        v.setPadding(dp(18), 0, dp(18), 0);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40ffffff), rounded(0xff2a2a2a, 22), rounded(0xffffffff, 22)));
        return v;
    }

    /** "5 minutes ago", in the language chosen in the app (Android's own wording follows the phone's language). */
    static String ago(Context c, long then) {
        long minutes = Math.max(0, System.currentTimeMillis() - then) / 60000;
        if (minutes < 1) return c.getString(R.string.time_now);
        if (minutes < 60) return c.getString(R.string.time_minutes, (int) minutes);
        if (minutes < 60 * 24) return c.getString(R.string.time_hours, (int) (minutes / 60));
        if (minutes < 60 * 24 * 7) return c.getString(R.string.time_days, (int) (minutes / (60 * 24)));
        return android.text.format.DateFormat.getMediumDateFormat(c).format(new java.util.Date(then));
    }

    /** The little Markdown that models use in short answers: **bold**, `code` and ``` blocks. */
    static CharSequence format(String text) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        boolean code = false;
        for (String line : text.split("\n", -1)) {
            if (line.trim().startsWith("```")) {
                code = !code;
                continue;
            }
            if (out.length() > 0) out.append('\n');
            int start = out.length();
            if (code) {
                out.append(line);
                mono(out, start);
                continue;
            }
            Matcher m = INLINE.matcher(line);
            int at = 0;
            while (m.find()) {
                out.append(line, at, m.start());
                int from = out.length();
                if (m.group(1) != null) {
                    out.append(m.group(1));
                    out.setSpan(new StyleSpan(Typeface.BOLD), from, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else {
                    out.append(m.group(2));
                    mono(out, from);
                }
                at = m.end();
            }
            out.append(line, at, line.length());
        }
        return out;
    }

    private static void mono(SpannableStringBuilder out, int from) {
        out.setSpan(new TypefaceSpan("monospace"), from, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        out.setSpan(new ForegroundColorSpan(Theme.code()), from, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /**
     * The "working on it" indicator. It says what the agent is doing at this
     * moment (thinking, running which command, reading which file, searching
     * the web for what) and, when there is nothing to add, shows a tip.
     *
     * Drawn by hand: a ring that turns around an icon for the kind of work,
     * a title with a light that runs over it, the time waited, and a bar
     * with a comet at the bottom. It reads the chat's state on every frame,
     * so the list need not be rebuilt when the work changes.
     */
    static final class Working extends View {
        private static final int[] RING = {0xffff7a45, 0xffd2a8ff, 0xff79c0ff, 0xff56d364, 0xffff7a45};
        /** One picture for each kind of work, in the order of R.array.activity_titles. */
        private static final int[] ICONS = {
                R.drawable.ic_bolt, R.drawable.ic_cloud, R.drawable.ic_bulb, R.drawable.ic_edit,
                R.drawable.ic_terminal, R.drawable.ic_box, R.drawable.ic_phone, R.drawable.ic_layers,
                R.drawable.ic_branch, R.drawable.ic_file, R.drawable.ic_edit, R.drawable.ic_search,
                R.drawable.ic_globe, R.drawable.ic_external, R.drawable.ic_list, R.drawable.ic_chat,
                R.drawable.ic_plug, R.drawable.ic_clock, R.drawable.ic_eye, R.drawable.ic_help};
        private static final long TIP_MS = 5200, FADE_MS = 380, TIPS_AFTER_MS = 3500;

        private final Chat chat;
        private final String[] titles, tips;
        private final String setupTitle;
        private final float dp, sp;
        private final int textColor, mutedColor, accentColor, trackColor;
        private final android.graphics.Paint ring = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final Drawable[] icons = new Drawable[ICONS.length];
        private final Drawable setupIcon;
        private final android.text.TextPaint title = new android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.text.TextPaint about = new android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.text.TextPaint tip = new android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint time = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint bar = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Matrix move = new android.graphics.Matrix();
        private final android.graphics.RectF box = new android.graphics.RectF();
        private android.graphics.Shader ringShader, shine, comet;
        private float shineWidth, cometWidth;
        /** The title on screen and when it came, for the change-over. */
        private String shownTitle = "", described = "";
        private long shownAt;

        /** Whether the line under the title follows the answer while it is being written. */
        boolean followWriting;

        Working(Context c, Chat chat, float density) {
            super(c);
            this.chat = chat;
            dp = density;
            sp = getResources().getDisplayMetrics().scaledDensity;
            titles = getResources().getStringArray(R.array.activity_titles);
            tips = getResources().getStringArray(R.array.tips);
            setupTitle = c.getString(R.string.activity_setup);
            textColor = Theme.text();
            mutedColor = Theme.muted();
            accentColor = Theme.accent();
            trackColor = Theme.surfaceHigh();
            ring.setStyle(android.graphics.Paint.Style.STROKE);
            ring.setStrokeWidth(2.6f * dp);
            ring.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            for (int i = 0; i < ICONS.length; i++) icons[i] = Ui.icon(c, ICONS[i], textColor);
            setupIcon = Ui.icon(c, R.drawable.ic_download, textColor);
            title.setTextSize(15 * sp);
            title.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            about.setTextSize(12 * sp);
            about.setTypeface(Typeface.MONOSPACE);
            about.setColor(mutedColor);
            tip.setTextSize(12.5f * sp);
            tip.setColor(mutedColor);
            time.setTextSize(12 * sp);
            time.setColor(mutedColor);
            time.setTextAlign(android.graphics.Paint.Align.RIGHT);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            // Drawn into a small picture by the processor, which the graphics chip then only has to
            // show: gradients on text and on arcs are not safe on every phone's graphics driver.
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int height = (int) (10 * dp + 20 * sp + 18 * sp + 12 * dp);
            setMeasuredDimension(resolveSize((int) (290 * dp), widthSpec), resolveSize(height, heightSpec));
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            float r = 15 * dp;
            ringShader = new android.graphics.SweepGradient(r + 3 * dp, centerY(), RING, null);
            shineWidth = 90 * dp;
            // the title in its own colour, with a band of the accent colour to slide over it
            shine = new android.graphics.LinearGradient(0, 0, shineWidth, 0,
                    new int[]{textColor, accentColor, textColor}, null, android.graphics.Shader.TileMode.CLAMP);
            cometWidth = Math.max(60 * dp, w * 0.32f);
            comet = new android.graphics.LinearGradient(0, 0, cometWidth, 0,
                    new int[]{accentColor & 0x00ffffff, accentColor, RING[1], RING[1] & 0x00ffffff},
                    new float[]{0f, 0.45f, 0.7f, 1f}, android.graphics.Shader.TileMode.CLAMP);
        }

        private float centerY() {
            return 6 * dp + (20 * sp + 18 * sp) / 2;
        }

        static String clock(long ms) {
            long s = ms / 1000;
            return s < 60 ? s + "s" : s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60;
        }

        /** The picture for a kind of work, for the task strip above the messages. */
        static int iconRes(int kind) {
            return ICONS[Math.max(0, Math.min(kind, ICONS.length - 1))];
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            long now = android.os.SystemClock.elapsedRealtime();
            long waited = Math.max(0, now - chat.startedAt());
            int w = getWidth();

            // What is going on: agent preparation (which can include installation), or active work.
            String status = chat.status();
            int kind = Math.max(0, Math.min(titles.length - 1, chat.activity()));
            String name = status.isEmpty() ? titles[kind] : setupTitle;
            // Show the human-readable activity, not shell commands or raw output.
            String detail = "";
            boolean writing = false;
            if (followWriting && status.isEmpty() && kind == Chat.ACT_WRITE && detail.isEmpty()) {
                // over another app the answer itself is not on screen: show its latest words
                String words = chat.writing();
                if (words.length() > 240) words = words.substring(words.length() - 240);
                detail = words.replaceAll("\\s+", " ").trim();
                writing = !detail.isEmpty();
            }
            Drawable glyph = status.isEmpty() ? icons[Math.min(kind, icons.length - 1)] : setupIcon;
            if (!name.equals(shownTitle)) {
                shownTitle = name;
                shownAt = now;
            }
            String say = detail.isEmpty() || writing ? name : name + ": " + detail;
            if (!say.equals(described)) {
                described = say;
                setContentDescription(say);
            }
            float arrive = Math.min(1f, (now - shownAt) / 240f);

            // the ring: three quarters of a circle that turns, a dot going the other way, the icon inside
            float r = 15 * dp, cx = r + 3 * dp, cy = centerY();
            float pulse = (float) Math.sin(now / 420.0);
            fill.setColor(accentColor);
            fill.setAlpha((int) (26 + 16 * pulse));
            canvas.drawCircle(cx, cy, r + (1.5f + 1.5f * pulse) * dp, fill);
            fill.setColor(trackColor);
            fill.setAlpha(255);
            canvas.drawCircle(cx, cy, r - 1.5f * dp, fill);
            float turn = (now % 1600) / 1600f * 360f;
            canvas.save();
            canvas.rotate(turn, cx, cy);
            ring.setShader(ringShader);
            box.set(cx - r, cy - r, cx + r, cy + r);
            canvas.drawArc(box, 0, 270, false, ring);
            canvas.restore();
            double back = -(now % 2600) / 2600.0 * 2 * Math.PI;
            fill.setColor(RING[2]);
            canvas.drawCircle(cx + (float) Math.cos(back) * (r + 0.5f * dp), cy + (float) Math.sin(back) * (r + 0.5f * dp),
                    2.2f * dp, fill);
            // the icon drops in when the work changes
            float half = 8 * dp, drop = (1 - arrive) * 9 * dp;
            glyph.setBounds(Math.round(cx - half), Math.round(cy - half - drop),
                    Math.round(cx + half), Math.round(cy + half - drop));
            glyph.setAlpha((int) (255 * arrive));
            canvas.save();
            canvas.clipRect(cx - r, cy - r, cx + r, cy + r);
            glyph.draw(canvas);
            canvas.restore();

            // first line: the title, with a light running over it, and the time waited
            float left = 2 * r + 14 * dp;
            float line1 = 6 * dp + 20 * sp * 0.74f;
            String clock = waited >= 3000 ? clock(waited) : "";
            float clockRoom = clock.isEmpty() ? 0 : time.measureText(clock) + 8 * dp;
            if (!clock.isEmpty()) canvas.drawText(clock, w - 1 * dp, line1, time);
            CharSequence heading = android.text.TextUtils.ellipsize(name, title, w - left - clockRoom,
                    android.text.TextUtils.TruncateAt.END);
            float headingWidth = title.measureText(heading, 0, heading.length());
            float sweep = (now % 2000) / 2000f;
            move.setTranslate(left - shineWidth + sweep * (headingWidth + 2 * shineWidth), 0);
            shine.setLocalMatrix(move);
            title.setShader(shine);
            title.setAlpha((int) (255 * arrive));
            canvas.drawText(heading, 0, heading.length(), left, line1 + (1 - arrive) * 6 * dp, title);

            // second line: what exactly (the command, the file, the search), or a tip while there is nothing to say
            float line2 = 6 * dp + 20 * sp + 18 * sp * 0.7f;
            if (!detail.isEmpty()) {
                // thoughts are followed at their end, everything else is read from its start
                boolean thinking = writing || (status.isEmpty() && kind == Chat.ACT_THINK);
                CharSequence what = android.text.TextUtils.ellipsize((thinking ? "" : "\u203a ") + detail, about,
                        w - left, thinking ? android.text.TextUtils.TruncateAt.START : android.text.TextUtils.TruncateAt.END);
                about.setAlpha((int) (255 * arrive));
                canvas.drawText(what, 0, what.length(), left, line2, about);
            } else if (waited >= TIPS_AFTER_MS && tips.length > 0) {
                long since = waited - TIPS_AFTER_MS;
                long into = since % TIP_MS;
                float in = Math.min(1f, into / (float) FADE_MS);
                float out = Math.max(0f, (into - (TIP_MS - FADE_MS)) / (float) FADE_MS);
                CharSequence words = android.text.TextUtils.ellipsize(tips[(int) (since / TIP_MS % tips.length)], tip,
                        w - left, android.text.TextUtils.TruncateAt.END);
                tip.setAlpha((int) (255 * Math.min(in, 1 - out)));
                canvas.drawText(words, 0, words.length(), left, line2 + (1 - in) * 5 * dp - out * 5 * dp, tip);
            }

            // the bar: a comet that crosses it, slow at the ends and fast in the middle
            float top = getHeight() - 5 * dp, thick = 3 * dp;
            bar.setShader(null);
            bar.setColor(trackColor);
            box.set(0, top, w, top + thick);
            canvas.drawRoundRect(box, thick / 2, thick / 2, bar);
            float t = (now % 1500) / 1500f;
            float eased = t < 0.5f ? 2 * t * t : 1 - (float) Math.pow(-2 * t + 2, 2) / 2;
            float head = -cometWidth + eased * (w + cometWidth);
            move.setTranslate(head, 0);
            comet.setLocalMatrix(move);
            bar.setShader(comet);
            canvas.save();
            canvas.clipRect(0, top, w, top + thick);
            box.set(Math.max(0, head), top, Math.min(w, head + cometWidth), top + thick);
            canvas.drawRoundRect(box, thick / 2, thick / 2, bar);
            canvas.restore();

            postInvalidateDelayed(24); // about 40 pictures a second: smooth, and easy on the battery
        }
    }

    // ------------------------------------------------------------ helpers

    /** 24000 ms as "24.0s", 400 as "0.4s" — the "Done · Ns" line. */
    private String seconds(long ms) {
        return String.format(java.util.Locale.ROOT, "%.1fs", ms / 1000f);
    }

    /**
     * A command that destroys things, waiting for the tap: the exact command on
     * its own, a question, and the two answers. Allow and Deny each say their
     * word to the agent, which then does — or does not — run it.
     */
    private void addApproval(final LinearLayout parent, final Chat.Message m) {
        final Context c = getContext();
        final String command = m.approve;

        LinearLayout card = new LinearLayout(c);
        card.setOrientation(VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(12));
        card.setBackground(Ui.card(c, 14));

        TextView question = new TextView(c);
        question.setText(c.getString(R.string.approve_question));
        question.setTextColor(TEXT);
        question.setTextSize(14);
        question.setTypeface(Ui.medium());
        Ui.leading(question, R.drawable.ic_alert, 0xFFFFA02E, 14, 5);
        card.addView(question);

        TextView cmd = new TextView(c);
        cmd.setText(command);
        cmd.setTextColor(0xFFFFFFFF);
        cmd.setTextSize(13);
        cmd.setTypeface(Typeface.MONOSPACE);
        cmd.setSingleLine(false);
        cmd.setEllipsize(null);
        cmd.setTextIsSelectable(true);
        cmd.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable cmdBack = new GradientDrawable();
        cmdBack.setColor(Theme.code() != 0 ? Theme.code() : 0xFF1C1C1E);
        cmdBack.setCornerRadius(dp(8));
        cmd.setBackground(cmdBack);
        LayoutParams cmdSize = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cmdSize.topMargin = dp(8);
        card.addView(cmd, cmdSize);

        LinearLayout buttons = new LinearLayout(c);
        buttons.setOrientation(HORIZONTAL);
        buttons.setGravity(Gravity.CENTER_VERTICAL);

        TextView deny = button(c.getString(R.string.approve_deny), c.getString(R.string.approve_deny));
        deny.setTextColor(TEXT);
        deny.setBackground(pressable(SURFACE, 10));
        LayoutParams denySize = new LayoutParams(0, dp(40), 1);
        denySize.rightMargin = dp(8);
        deny.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (chat != null) chat.approve(false);
            }
        });
        pressScale(deny);
        buttons.addView(deny, denySize);

        TextView allow = button(c.getString(R.string.approve_allow), c.getString(R.string.approve_allow));
        allow.setTextColor(ON_ACCENT);
        allow.setBackground(pressable(ACCENT, 10));
        LayoutParams allowSize = new LayoutParams(0, dp(40), 1);
        allow.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (chat != null) chat.approve(true);
            }
        });
        pressScale(allow);
        buttons.addView(allow, allowSize);

        LayoutParams buttonsSize = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        buttonsSize.topMargin = dp(10);
        card.addView(buttons, buttonsSize);

        LayoutParams cardSize = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardSize.topMargin = dp(10);
        parent.addView(card, cardSize);
    }

    private TextView button(String text, String description) {
        TextView v = new TextView(getContext());
        v.setText(text);
        v.setContentDescription(description);
        v.setGravity(Gravity.CENTER);
        v.setTextColor(TEXT);
        v.setTextSize(14);
        v.setSingleLine(true);
        v.setClickable(true);
        v.setPadding(dp(14), 0, dp(14), 0);
        return v;
    }

    private Drawable rounded(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private Drawable pressable(int color, float radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(Theme.ripple()),
                rounded(color, radiusDp), rounded(0xffffffff, radiusDp));
    }

    private int dp(float value) {
        return Math.round(value * density);
    }
}
