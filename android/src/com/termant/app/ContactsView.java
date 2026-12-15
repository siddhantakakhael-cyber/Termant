package com.termant.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The people this phone knows, and the way to call any of them. A tap on a
 * contact dials the number, and the app keeps its own line in the call log —
 * who, when, so the Calls tab can say how many times. The tab asks for the
 * phone book by itself the first time it is opened, and says plainly what
 * it is doing at every step — waiting, allowed, or an empty book.
 */
final class ContactsView extends LinearLayout {
    interface Host {
        /** Dial a number from a contact. */
        void onCallNumber(String name, String number);

        /** The list needs the phone book: ask for it, the answer comes back to refresh(). */
        void onAskContacts();
    }

    private final Host host;
    private final LinearLayout content;
    /** The ask goes out by itself once per waking of the app, not again on a denial. */
    private boolean askedThisSession;
    private final int BG = Theme.bg(), SURFACE = Theme.surface(),
            SURFACE_HIGH = Theme.surfaceHigh(), TEXT = Theme.text(), MUTED = Theme.muted(),
            ACCENT = Theme.accent();

    ContactsView(Context context, Host host) {
        super(context);
        this.host = host;
        setOrientation(VERTICAL);
        setBackgroundColor(BG);

        // the head of the tab: the mark and the name, the way a phone keeps its people
        LinearLayout head = new LinearLayout(context);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(16), dp(12), dp(16), dp(2));
        TextView title = new TextView(context);
        title.setText(R.string.contacts_title);
        title.setTextSize(Ui.TITLE);
        title.setTypeface(Ui.medium());
        title.setTextColor(TEXT);
        Ui.leading(title, R.drawable.ic_person, ACCENT, 20, 8);
        head.addView(title);
        addView(head);

        TextView note = new TextView(context);
        note.setText(R.string.contacts_note);
        note.setTextSize(12.5f);
        note.setTextColor(MUTED);
        note.setPadding(dp(18), 0, dp(16), dp(8));
        addView(note);

        content = new LinearLayout(context);
        content.setOrientation(VERTICAL);
        content.setPadding(dp(12), dp(2), dp(12), dp(12));
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.addView(content);
        addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        refresh(false);
    }

    /**
     * The list, or the ask for the permission it needs. With autoAsk (the tab
     * being opened by the person), the ask goes out by itself the first time
     * in this waking — a tab that waits for a tap is a tab the phone forgets;
     * without it (the app starting) the card waits quietly for its tap.
     */
    void refresh(boolean autoAsk) {
        content.removeAllViews();
        final Context c = getContext();
        Activity a = (Activity) c;
        if (a.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            askCard(a);
            if (autoAsk && !askedThisSession) {
                askedThisSession = true;
                host.onAskContacts();
            }
            return;
        }
        load(a);
    }

    /** The answer to a permission ask, from wherever it came. */
    void refresh() {
        refresh(true);
    }

    /** The phone book is the phone's own: the ask, with a button that means it. */
    private void askCard(Activity a) {
        final Context c = getContext();
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        card.setBackground(Ui.glowCard(c, Ui.R_CARD));

        TextView t = new TextView(c);
        t.setText(R.string.contacts_allow);
        t.setTextSize(14.5f);
        t.setTextColor(TEXT);
        t.setGravity(Gravity.CENTER);
        t.setLineSpacing(dp(2), 1f);
        card.addView(t);

        TextView b = Ui.primaryButton(c, c.getString(R.string.contacts_allow_button));
        int h = dp(42);
        b.setMinHeight(h);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, h);
        size.topMargin = dp(14);
        b.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                host.onAskContacts();
            }
        });
        card.addView(b, size);
        content.addView(card, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** The phone's own people, on a worker: the query may take a breath. */
    private void load(final Activity a) {
        TextView waiting = new TextView(a);
        waiting.setText(R.string.contacts_loading);
        waiting.setTextColor(MUTED);
        waiting.setTextSize(13);
        waiting.setGravity(Gravity.CENTER);
        waiting.setPadding(dp(4), dp(24), dp(4), dp(24));
        content.addView(waiting);
        new Thread("contacts-load") {
            @Override
            public void run() {
                final List<String[]> rows = new ArrayList<>();
                try {
                    Cursor cur = a.getContentResolver().query(
                            android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                            new String[]{
                                    android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                                    android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER,
                            },
                            null, null,
                            android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE NOCASE ASC");
                    if (cur != null) {
                        while (cur.moveToNext() && rows.size() < 300) {
                            String name = cur.getString(0);
                            String number = cur.getString(1);
                            if (number == null || number.trim().isEmpty()) continue;
                            if (name == null || name.trim().isEmpty()) name = number;
                            rows.add(new String[]{name.trim(), number.trim()});
                        }
                        cur.close();
                    }
                } catch (Exception e) {
                    // no contacts on this phone, or the book is locked
                }
                a.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        content.removeAllViews();
                        show(rows);
                    }
                });
            }
        }.start();
    }

    private void show(List<String[]> rows) {
        final Context c = getContext();
        if (rows.isEmpty()) {
            LinearLayout none = new LinearLayout(c);
            none.setOrientation(VERTICAL);
            none.setGravity(Gravity.CENTER_HORIZONTAL);
            none.setPadding(dp(10), dp(20), dp(10), dp(20));
            TextView icon = new TextView(c);
            icon.setText("\u260E");
            icon.setTextSize(30);
            icon.setTextColor(MUTED);
            none.addView(icon);
            TextView t = new TextView(c);
            t.setText(R.string.contacts_none);
            t.setTextColor(MUTED);
            t.setTextSize(13);
            t.setGravity(Gravity.CENTER);
            int pad = dp(16);
            t.setPadding(pad, dp(8), pad, 0);
            none.addView(t);
            content.addView(none, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            return;
        }
        for (final String[] row : rows) {
            final String name = row[0];
            final String number = row[1];
            LinearLayout card = new LinearLayout(c);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(12), dp(8), dp(8), dp(8));
            card.setBackground(Ui.cardButton(c, Ui.R_ROW));

            // the person: a glowing mark with the first of their name
            TextView avatar = new TextView(c);
            avatar.setText(initials(name));
            avatar.setTextSize(Ui.LABEL);
            avatar.setTypeface(Ui.medium());
            avatar.setTextColor(0xffffffff);
            avatar.setGravity(Gravity.CENTER);
            int av = dp(40);
            avatar.setBackground(Ui.gradient(c, Theme.accent(), Theme.accent2(), av / 2f));
            card.addView(avatar, new LayoutParams(av, av));

            LinearLayout lines = new LinearLayout(c);
            lines.setOrientation(VERTICAL);
            lines.setPadding(dp(12), 0, dp(6), 0);
            TextView n = new TextView(c);
            n.setText(name);
            n.setTextSize(15);
            n.setTypeface(Ui.medium());
            n.setTextColor(TEXT);
            n.setSingleLine(true);
            n.setEllipsize(android.text.TextUtils.TruncateAt.END);
            lines.addView(n);
            TextView num = new TextView(c);
            num.setText(number);
            num.setTextSize(12.5f);
            num.setTextColor(MUTED);
            num.setSingleLine(true);
            num.setEllipsize(android.text.TextUtils.TruncateAt.END);
            lines.addView(num);
            card.addView(lines, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            // the dial: the phone's own glow, the way the app's line glows
            TextView dial = new TextView(c);
            dial.setText("\u260E");
            dial.setTextSize(16);
            dial.setTextColor(Theme.onAccent());
            dial.setGravity(Gravity.CENTER);
            int db = dp(42);
            dial.setBackground(Ui.gradient(c, Theme.accent(), Theme.accent2(), db / 2f));
            dial.setContentDescription(c.getString(R.string.contact_call, name));
            dial.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    host.onCallNumber(name, number);
                }
            });
            card.addView(dial, new LayoutParams(db, db));
            card.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    host.onCallNumber(name, number);
                }
            });
            LinearLayout.LayoutParams size = new LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            size.bottomMargin = dp(6);
            content.addView(card, size);
        }
    }

    /** The first of the name, for the mark: two when the name is two words. */
    private static String initials(String name) {
        String n = name.trim();
        if (n.isEmpty()) return "?";
        StringBuilder out = new StringBuilder();
        out.append(n.substring(0, 1).toUpperCase());
        int space = n.indexOf(' ');
        if (space > 0 && space + 1 < n.length()) out.append(n.charAt(space + 1));
        return out.toString().toUpperCase();
    }

    private int dp(float value) {
        return (int) (getResources().getDisplayMetrics().density * value);
    }
}
