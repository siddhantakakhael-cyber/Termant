package com.termant.app;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * The voice screen: a big ear in the middle, the personas around it, and the
 * talk as it happens. The words come in through the phone's ear, the answer
 * is spoken back, and every word stays in the chat, where the work is seen
 * and done.
 */
final class VoiceView extends LinearLayout {

    interface Host {
        void onSettings();

        /** Opens the ear (or closes it while it is open). */
        void onMic();

        /** The words are in the chat: see them there. */
        void onOpenChat();
    }

    private static final int TRANSCRIPT = 8;
    private final Host host;

    private Chat chat;
    private TextView personaName;
    private LinearLayout personaRow;
    private final android.widget.HorizontalScrollView personaScroll;
    private ImageView mic;
    private TextView micLabel;
    private TextView heard;
    private LinearLayout talk;
    private final ScrollView talkScroll;
    private StatusRow status;
    private final android.os.Handler poller = new android.os.Handler();

    /** The number of the last answer that has been spoken; a new chat starts at 0. */
    private int spokenCount;
    /** What the talk looked like last time, so a row is only rebuilt when it changes. */
    private String talkShape;
    private TextView writing;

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

        // top bar: the name, and the way back to the chat and the settings
        LinearLayout bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), dp(6), dp(10), dp(6));
        TextView title = new TextView(context);
        title.setText(R.string.voice_title);
        title.setTextColor(Theme.text());
        title.setTextSize(Ui.TITLE);
        title.setTypeface(Ui.medium());
        title.setSingleLine(true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(dp(6), 0, 0, 0);
        Ui.leading(title, R.drawable.ic_mic, Theme.accent(), 17, 7);
        bar.addView(title, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageView toChat = Ui.iconButton(context, R.drawable.ic_chat,
                context.getString(R.string.tab_chat), Theme.text(), 40, 21);
        toChat.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                host.onOpenChat();
            }
        });
        pressScale(toChat);
        bar.addView(toChat, new LayoutParams(dp(40), dp(40)));
        ImageView gear = Ui.iconButton(context, R.drawable.ic_settings,
                context.getString(R.string.settings), Theme.text(), 40, 21);
        gear.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                host.onSettings();
            }
        });
        pressScale(gear);
        bar.addView(gear, new LayoutParams(dp(40), dp(40)));
        addView(bar);

        // who speaks: the personas, one tap away from each other
        personaName = new TextView(context);
        personaName.setTextSize(Ui.CAPTION);
        personaName.setTextColor(Theme.muted());
        personaName.setPadding(dp(14), dp(8), 0, 0);
        addView(personaName);
        personaRow = new LinearLayout(context);
        personaRow.setGravity(Gravity.CENTER_VERTICAL);
        personaRow.setPadding(dp(12), dp(4), dp(12), dp(6));
        personaScroll = new HorizontalScrollView(context);
        personaScroll.setHorizontalScrollBarEnabled(false);
        personaScroll.addView(personaRow);
        addView(personaScroll);

        TextView note = new TextView(context);
        note.setText(R.string.voice_screen_note);
        note.setTextColor(Theme.muted());
        note.setTextSize(Ui.CAPTION);
        note.setLineSpacing(dp(2), 1);
        note.setPadding(dp(16), dp(2), dp(16), 0);
        addView(note);

        // the ear: a ring, a mark, a word; the words come under it as they are spoken
        LinearLayout middle = new LinearLayout(context);
        middle.setOrientation(VERTICAL);
        middle.setGravity(Gravity.CENTER);
        middle.setPadding(dp(16), dp(10), dp(16), dp(6));

        android.widget.FrameLayout ringWrap = new android.widget.FrameLayout(context);
        GradientDrawable ringBack = new GradientDrawable();
        ringBack.setShape(GradientDrawable.OVAL);
        ringBack.setColor(Theme.surfaceHigh());
        ringBack.setStroke(dp(1) + 1, Theme.outline());
        ImageView ring = new ImageView(context);
        ring.setBackground(ringBack);
        ringWrap.addView(ring, new android.widget.FrameLayout.LayoutParams(dp(128), dp(128)));

        GradientDrawable micBack = new GradientDrawable();
        micBack.setShape(GradientDrawable.OVAL);
        micBack.setColor(Theme.surfaceHigh());
        mic = new ImageView(context);
        mic.setBackground(micBack);
        mic.setContentDescription(context.getString(R.string.voice_tap_speak));
        mic.setImageDrawable(Ui.icon(context, R.drawable.ic_mic, Theme.muted()));
        mic.setOnClickListener(new OnClickListener() {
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
        pressScale(mic);
        ringWrap.addView(mic, new android.widget.FrameLayout.LayoutParams(dp(104), dp(104), Gravity.CENTER));
        middle.addView(ringWrap);

        micLabel = new TextView(context);
        micLabel.setTextSize(15);
        micLabel.setTypeface(Ui.medium());
        micLabel.setTextColor(Theme.text());
        micLabel.setGravity(Gravity.CENTER);
        micLabel.setPadding(0, dp(14), 0, 0);
        middle.addView(micLabel);

        heard = new TextView(context);
        heard.setTextSize(Ui.BODY);
        heard.setTextColor(Theme.muted());
        heard.setLineSpacing(dp(3), 1);
        heard.setGravity(Gravity.CENTER);
        heard.setMaxLines(3);
        heard.setPadding(0, dp(10), 0, 0);
        heard.setVisibility(GONE);
        middle.addView(heard);
        addView(middle, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // the talk: the last words of the chat, the way they were spoken
        talk = new LinearLayout(context);
        talk.setOrientation(VERTICAL);
        talk.setPadding(dp(14), dp(4), dp(14), dp(6));
        talkScroll = new ScrollView(context);
        talkScroll.setFillViewport(true);
        talkScroll.addView(talk);
        addView(talkScroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // where the agent works: the same line the chat has, with the screen's window
        status = new StatusRow(context);
        LayoutParams statusSize = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusSize.leftMargin = dp(12);
        statusSize.rightMargin = dp(12);
        statusSize.bottomMargin = dp(8);
        addView(status, statusSize);

        refreshPersonas();
        refreshMic();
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
            talkShape = "";
            writing = null;
        }
        status.bind(chat);
        poller.removeCallbacks(poll);
        poller.post(poll);
    }

    void detach() {
        if (chat != null) {
            status.bind(null);
            chat = null;
        }
        poller.removeCallbacks(poll);
        talkShape = "";
        writing = null;
        setHeard("");
    }

    // ------------------------------------------------------------ the ear

    /** The phone's ear says when it opens and closes; the big button follows. */
    void setListening(boolean on) {
        if (listening == on) {
            refreshMic();
            return;
        }
        listening = on;
        if (!on) setHeard("");
        refreshMic();
    }

    /** The words still coming, while the ear is open; gone when it closes. */
    void setHeard(String words) {
        if (words == null || words.isEmpty()) {
            heard.setVisibility(GONE);
        } else {
            heard.setVisibility(VISIBLE);
            heard.setText(words);
        }
    }

    /** The button and its word: idle, open, or the line speaking. */
    private void refreshMic() {
        String words;
        int back, icon;
        if (listening) {
            words = getContext().getString(R.string.voice_listening);
            back = Theme.accent();
            icon = Theme.onAccent();
        } else if (Speak.speaking()) {
            words = getContext().getString(R.string.voice_screen_speaking);
            back = Theme.accentSoft();
            icon = Theme.accent();
        } else {
            words = getContext().getString(R.string.voice_tap_speak);
            back = Theme.surfaceHigh();
            icon = Theme.muted();
        }
        GradientDrawable backDraw = (GradientDrawable) mic.getBackground();
        backDraw.setColor(back);
        mic.setImageDrawable(Ui.icon(getContext(), R.drawable.ic_mic, icon));
        micLabel.setText(words);
    }

    // ------------------------------------------------------------ the personas

    /** The personas in a row; the one that speaks stands lit. */
    private void refreshPersonas() {
        Context c = getContext();
        String current = Config.persona(c);
        personaName.setText(c.getString(Chat.personaLabelRes(current, true)));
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
            chip.setTextColor(on ? Theme.onAccent() : Theme.text());
            chip.setBackground(Ui.chip(c, on ? Theme.accent() : Theme.surfaceHigh(), 15));
            chip.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    Config.setPersona(getContext(), id);
                    // the name in the talk changes with the speaker
                    refreshPersonas();
                    talkShape = "";
                    update();
                }
            });
            pressScale(chip);
            LayoutParams size = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
            size.rightMargin = dp(6);
            personaRow.addView(chip, size);
        }
    }

    // ------------------------------------------------------------ the talk

    /** What the talk looks like, except the words of the last answer. */
    private String shape() {
        if (chat == null) return "";
        java.util.List<Chat.Message> ms = chat.messages();
        int last = ms.size() - 1;
        if (last < 0) return "empty";
        Chat.Message m = ms.get(last);
        return last + "|" + chat.isBusy() + "|" + m.user + "|" + m.failed
                + "|" + m.text.isEmpty() + "|" + Chat.personaLabelRes(Config.persona(getContext()), true);
    }

    /** The last words, as they were spoken; the answer that is coming in, word by word. */
    private void update() {
        if (chat == null || !isShown()) return;
        boolean busy = chat.isBusy();
        refreshMic(); // the line may have begun or ended speaking
        java.util.List<Chat.Message> ms = chat.messages();
        int last = ms.size() - 1;
        speakNewAnswers();
        if (last < 0) {
            if (!talkShape.equals("empty")) {
                talk.removeAllViews();
                talkShape = "empty";
            }
            return;
        }
        String now = shape();
        if (busy && writing != null && now.equals(talkShape)) {
            writing.setText(ms.get(last).text);
            toBottom();
            return;
        }
        talkShape = now;
        writing = null;
        int from = Math.max(0, last + 1 - TRANSCRIPT);
        talk.removeAllViews();
        for (int i = from; i <= last; i++) {
            Chat.Message m = ms.get(i);
            boolean working = busy && i == last;
            if (m.user) {
                TextView bubble = new TextView(getContext());
                bubble.setText(m.text);
                bubble.setTextColor(Theme.onAccent());
                bubble.setTextSize(Ui.BODY);
                bubble.setLineSpacing(dp(3), 1);
                GradientDrawable back = new GradientDrawable();
                back.setColor(Theme.accent());
                back.setCornerRadius(dp(18));
                bubble.setBackground(back);
                bubble.setPadding(dp(14), dp(9), dp(14), dp(9));
                LayoutParams size = new LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                size.gravity = Gravity.END;
                size.leftMargin = dp(44);
                size.topMargin = dp(8);
                talk.addView(bubble, size);
            } else if (!m.text.isEmpty() || working) {
                LinearLayout who = new LinearLayout(getContext());
                who.setOrientation(VERTICAL);
                TextView name = new TextView(getContext());
                name.setText(getContext().getString(Chat.personaLabelRes(Config.persona(getContext()), true)));
                name.setTextColor(Theme.muted());
                name.setTextSize(Ui.CAPTION);
                name.setTypeface(Ui.medium());
                name.setPadding(0, 0, 0, dp(4));
                who.addView(name);
                TextView text = new TextView(getContext());
                text.setText(m.text);
                text.setTextColor(m.failed ? Theme.error() : Theme.text());
                text.setTextSize(Ui.BODY);
                text.setLineSpacing(dp(3), 1);
                text.setTextIsSelectable(true);
                who.addView(text);
                if (working) writing = text;
                LayoutParams size = new LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                size.rightMargin = dp(40);
                size.topMargin = dp(10);
                talk.addView(who, size);
            }
        }
        toBottom();
    }

    private void toBottom() {
        // the window may still be settling when the talk comes in (the voice
        // face opens over the chat), and a fall into a view that is not
        // measured yet goes nowhere: the fall goes again a little later
        for (final long wait : new long[]{0, 250, 600}) {
            talkScroll.postDelayed(new Runnable() {
                @Override
                public void run() {
                    talkScroll.fullScroll(View.FOCUS_DOWN);
                }
            }, wait);
        }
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

    /** A press, the way the chips in the chat press. */
    private static void pressScale(final View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(80).start();
                        return true;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        view.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                        return true;
                }
                return false;
            }
        });
    }
}
