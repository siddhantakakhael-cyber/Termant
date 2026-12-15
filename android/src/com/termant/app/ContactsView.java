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
 * who, when, so the Calls tab can say how many times.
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
    private final int BG = Theme.bg(), SURFACE = Theme.surface(),
            SURFACE_HIGH = Theme.surfaceHigh(), TEXT = Theme.text(), MUTED = Theme.muted(),
            ACCENT = Theme.accent();

    ContactsView(Context context, Host host) {
        super(context);
        this.host = host;
        setOrientation(VERTICAL);
        setBackgroundColor(BG);

        TextView title = new TextView(context);
        title.setText(R.string.contacts_title);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TEXT);
        title.setPadding(dp(16), dp(14), dp(16), dp(2));
        addView(title);

        TextView note = new TextView(context);
        note.setText(R.string.contacts_note);
        note.setTextSize(12.5f);
        note.setTextColor(MUTED);
        note.setPadding(dp(16), 0, dp(16), dp(8));
        addView(note);

        content = new LinearLayout(context);
        content.setOrientation(VERTICAL);
        content.setPadding(dp(12), dp(2), dp(12), dp(12));
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.addView(content);
        addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        refresh();
    }

    /** The list, or the ask for the permission it needs. */
    void refresh() {
        content.removeAllViews();
        final Context c = getContext();
        Activity a = (Activity) c;
        if (a.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            LinearLayout card = new LinearLayout(c);
            card.setOrientation(VERTICAL);
            card.setPadding(dp(16), dp(12), dp(16), dp(12));
            card.setBackground(Ui.rounded(c, SURFACE, 14));

            TextView t = new TextView(c);
            t.setText(R.string.contacts_allow);
            t.setTextSize(15);
            t.setTextColor(TEXT);
            card.addView(t);

            TextView b = new TextView(c);
            b.setText(R.string.contacts_allow_button);
            b.setTextColor(ACCENT);
            b.setTextSize(14);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setGravity(Gravity.CENTER);
            b.setSingleLine(true);
            b.setClickable(true);
            b.setPadding(dp(14), 0, dp(14), 0);
            b.setBackground(Ui.chip(c, Theme.accentSoft(), 15));
            b.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    host.onAskContacts();
                }
            });
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
            size.topMargin = dp(8);
            card.addView(b, size);
            content.addView(card, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            return;
        }
        load(a);
    }

    /** The phone's own people, on a worker: the query may take a breath. */
    private void load(final Activity a) {
        TextView waiting = new TextView(a);
        waiting.setText(R.string.contacts_loading);
        waiting.setTextColor(MUTED);
        waiting.setTextSize(13);
        waiting.setPadding(dp(4), dp(8), dp(4), dp(8));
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
            TextView none = new TextView(c);
            none.setText(R.string.contacts_none);
            none.setTextColor(MUTED);
            none.setTextSize(13);
            none.setPadding(dp(6), dp(10), dp(6), dp(10));
            content.addView(none);
            return;
        }
        for (final String[] row : rows) {
            final String name = row[0];
            final String number = row[1];
            LinearLayout card = new LinearLayout(c);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(14), dp(10), dp(10), dp(10));
            card.setBackground(Ui.cardButton(c, Ui.R_ROW));

            LinearLayout lines = new LinearLayout(c);
            lines.setOrientation(VERTICAL);
            TextView n = new TextView(c);
            n.setText(name);
            n.setTextSize(15);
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

            android.widget.ImageView dial = Ui.iconButton(c, R.drawable.ic_phone,
                    c.getString(R.string.contact_call, name), ACCENT, 40, 18);
            dial.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    host.onCallNumber(name, number);
                }
            });
            card.addView(dial, new LayoutParams(dp(40), dp(40)));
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

    private int dp(float value) {
        return (int) (getResources().getDisplayMetrics().density * value);
    }
}
