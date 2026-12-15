package com.termant.app;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The call log of this phone's own voice line: who, when, how long, what was
 * said — and the one-tap way into a voice chat that keeps going without a
 * microphone button. The story lives in Ubuntu, next to the line itself.
 */
final class CallsView extends LinearLayout {
    interface Host {
        /** The one-tap voice chat, the phone's own line. */
        void onCallTermant();
    }

    private final Host host;
    private final LinearLayout content;
    private final int BG = Theme.bg(), SURFACE = Theme.surface(),
            SURFACE_HIGH = Theme.surfaceHigh(), TEXT = Theme.text(), MUTED = Theme.muted(),
            ACCENT = Theme.accent();

    CallsView(Context context, Host host) {
        super(context);
        this.host = host;
        setOrientation(VERTICAL);
        setBackgroundColor(BG);

        TextView title = new TextView(context);
        title.setText(R.string.calls_title);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TEXT);
        title.setPadding(dp(16), dp(14), dp(16), dp(2));
        addView(title);

        content = new LinearLayout(context);
        content.setOrientation(VERTICAL);
        content.setPadding(dp(12), dp(2), dp(12), dp(12));
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.addView(content);
        addView(scroll, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        refresh();
    }

    /** The card and the story, newest first. Called every time the tab is shown. */
    void refresh() {
        content.removeAllViews();
        final Context c = getContext();

        // the one-tap line: a voice chat that keeps going, no microphone button
        LinearLayout card = new LinearLayout(c);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(14), dp(12), dp(10), dp(12));
        card.setBackground(Ui.cardButton(c, Ui.R_ROW));

        LinearLayout lines = new LinearLayout(c);
        lines.setOrientation(VERTICAL);
        TextView n = new TextView(c);
        n.setText(R.string.call_termant);
        n.setTextSize(15);
        n.setTypeface(Typeface.DEFAULT_BOLD);
        n.setTextColor(ACCENT);
        lines.addView(n);
        TextView sub = new TextView(c);
        sub.setText(R.string.call_termant_note);
        sub.setTextSize(12.5f);
        sub.setTextColor(MUTED);
        lines.addView(sub);
        card.addView(lines, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        android.widget.ImageView go = Ui.iconButton(c, R.drawable.ic_phone, c.getString(R.string.call_termant), ACCENT, 44, 20);
        go.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                host.onCallTermant();
            }
        });
        card.addView(go, new LayoutParams(dp(44), dp(44)));
        card.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                host.onCallTermant();
            }
        });
        LinearLayout.LayoutParams cardSize = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardSize.bottomMargin = dp(12);
        content.addView(card, cardSize);

        TextView section = new TextView(c);
        section.setText(R.string.calls_section);
        section.setTextSize(12.5f);
        section.setTypeface(Ui.medium());
        section.setTextColor(MUTED);
        section.setPadding(dp(6), 0, dp(6), dp(6));
        content.addView(section);

        final TextView waiting = new TextView(c);
        waiting.setText(R.string.calls_loading);
        waiting.setTextColor(MUTED);
        waiting.setTextSize(13);
        waiting.setPadding(dp(6), dp(6), dp(6), dp(6));
        content.addView(waiting);

        new Thread("calls-load") {
            @Override
            public void run() {
                final List<String[]> sessions = readSessions();
                ((android.app.Activity) c).runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (content.indexOfChild(waiting) >= 0) content.removeView(waiting);
                        show(sessions);
                    }
                });
            }
        }.start();
    }

    /**
     * The story, newest first: {when-shown, detail, snippet} per line.
     * A picked call pairs its START with its END; a missed ring stands alone;
     * an OUT line is a number the app dialed from the Contacts tab.
     */
    private List<String[]> readSessions() {
        List<String[]> out = new ArrayList<>();
        try {
            File dir = new File(Ubuntu.rootfs(getContext()), "usr/local/lib/termant/gvoice");
            if (!dir.isDirectory()) return out;
            List<String> log = lines(new File(dir, "calls.log"));
            List<String> tr = lines(new File(dir, "transcript.txt"));
            SimpleDateFormat when = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
            SimpleDateFormat shown = new SimpleDateFormat("d MMM, h:mm a", Locale.getDefault());
            for (int i = log.size() - 1; i >= 0 && out.size() < 30; i--) {
                String[] f = log.get(i).split(" ");
                if (f.length < 2) continue;
                try {
                    long epoch = Long.parseLong(f[f.length - 1]);
                    if (f[0].equals("START")) {
                        String detail = c_text(R.string.call_open); // until the END says otherwise
                        String snippet = firstSaid(tr, when, epoch);
                        for (int k = i + 1; k < log.size(); k++) {
                            String[] g = log.get(k).split(" ");
                            if (g.length < 3 || !g[0].equals("END")) continue;
                            long sec = 0;
                            try {
                                sec = Long.parseLong(g[1]);
                            } catch (NumberFormatException e) {
                                // the line was torn; the story is still a story
                            }
                            detail = sec >= 60
                                    ? getResources().getString(R.string.call_dur, String.valueOf(sec / 60))
                                    : sec + " s";
                            break;
                        }
                        out.add(new String[]{shown.format(new java.util.Date(epoch * 1000)), detail, snippet});
                    } else if (f[0].equals("MISSED")) {
                        out.add(new String[]{shown.format(new java.util.Date(epoch * 1000)), c_text(R.string.call_missed), ""});
                    } else if (f[0].equals("OUT") && f.length >= 3) {
                        StringBuilder num = new StringBuilder();
                        for (int j = 1; j < f.length - 1; j++) num.append(f[j]);
                        out.add(new String[]{shown.format(new java.util.Date(epoch * 1000)), c_text(R.string.call_out), num.toString()});
                    }
                } catch (NumberFormatException e) {
                    // a torn line; the next one still stands
                }
            }
        } catch (Exception e) {
            // the line is not installed yet
        }
        return out;
    }

    /** The first thing the other side said in or after the given minute. */
    private static String firstSaid(List<String> tr, SimpleDateFormat when, long from) {
        for (String line : tr) {
            if (!line.startsWith("[") || !line.contains("] HER: ")) continue;
            try {
                String ts = line.substring(1, line.indexOf(']'));
                long at = when.parse(ts).getTime() / 1000;
                if (at < from) continue;
                String text = line.substring(line.indexOf("] HER: ") + 7).trim();
                if (text.length() > 90) text = text.substring(0, 90).trim() + " …";
                return text;
            } catch (Exception e) {
                // this line is not a line
            }
        }
        return "";
    }

    private static List<String> lines(File f) {
        List<String> out = new ArrayList<>();
        if (!f.isFile()) return out;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(f));
            String line;
            while ((line = r.readLine()) != null && out.size() < 2000) if (!line.trim().isEmpty()) out.add(line);
        } catch (Exception e) {
            // the story is what it is
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (Exception e) {
                    // it was already closed
                }
            }
        }
        return out;
    }

    private void show(List<String[]> sessions) {
        final Context c = getContext();
        if (sessions.isEmpty()) {
            TextView none = new TextView(c);
            none.setText(R.string.calls_none);
            none.setTextColor(MUTED);
            none.setTextSize(13);
            none.setPadding(dp(6), dp(8), dp(6), dp(8));
            content.addView(none);
            return;
        }
        for (String[] s : sessions) {
            LinearLayout card = new LinearLayout(c);
            card.setOrientation(VERTICAL);
            card.setPadding(dp(14), dp(10), dp(14), dp(10));
            card.setBackground(Ui.rounded(c, SURFACE, 14));

            LinearLayout top = new LinearLayout(c);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView t = new TextView(c);
            t.setText(s[0] + "  ·  " + s[1]);
            t.setTextSize(13.5f);
            t.setTextColor(TEXT);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            top.addView(t, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            card.addView(top);

            if (!s[2].isEmpty()) {
                TextView snip = new TextView(c);
                snip.setText("“" + s[2] + "”");
                snip.setTextSize(12.5f);
                snip.setTextColor(MUTED);
                snip.setMaxLines(2);
                snip.setPadding(0, dp(3), 0, 0);
                card.addView(snip);
            }
            LinearLayout.LayoutParams size = new LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            size.bottomMargin = dp(6);
            content.addView(card, size);
        }
    }

    private String c_text(int res) {
        return getResources().getString(res);
    }

    private int dp(float value) {
        return (int) (getResources().getDisplayMetrics().density * value);
    }
}
