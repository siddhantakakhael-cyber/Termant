package com.termant.app;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The skills the agent has learned on this phone, kept in Ubuntu as one file a skill.
 * The message box offers them when the user types @: this reads them and shows the
 * ones whose name fits, and a pick points the message at the skill with @name.
 */
final class Skills {
    /** One skill: its name (the file's) and what it is for (the what: field). */
    static class Skill {
        final String name;
        final String what;

        Skill(String name, String what) {
            this.name = name;
            this.what = what;
        }
    }

    /** Called when the user picks a skill from the offer; the offer closes itself. */
    interface Pick {
        void onPick(String name);
    }

    /**
     * An @ offer over the message box, open until it is dismissed: it is opened with
     * the first fitting skills, and as the user keeps typing the name the rows are
     * refiltered in place, so the sheet does not rise again on every letter.
     */
    static class Sheet {
        final android.app.Dialog dialog;
        final LinearLayout rows;
        final Pick pick;

        Sheet(android.app.Dialog dialog, LinearLayout rows, Pick pick) {
            this.dialog = dialog;
            this.rows = rows;
            this.pick = pick;
        }

        boolean isShowing() {
            return dialog.isShowing();
        }

        void filter(String prefix) {
            fill(prefix);
        }

        /**
         * The most rows the sheet holds: enough for a glance, and more skills
         * are found by typing the name on, which narrows the list.
         */
        private static final int MAX_ROWS = 10;

        private void fill(final String prefix) {
            rows.removeAllViews();
            Context c = rows.getContext();
            final int MUTED = Theme.muted(), ACCENT = Theme.accent();
            List<Skill> skills = new ArrayList<>();
            for (Skill s : list(c))
                if (TextUtils.isEmpty(prefix) || s.name.startsWith(prefix)) skills.add(s);
            if (skills.size() > MAX_ROWS) skills = skills.subList(0, MAX_ROWS);
            if (skills.isEmpty()) {
                TextView empty = new TextView(c);
                empty.setText(R.string.skills_empty);
                empty.setTextColor(MUTED);
                empty.setTextSize(15);
                empty.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 12));
                rows.addView(empty);
                return;
            }
            for (final Skill s : skills) {
                LinearLayout row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(c, 12), dp(c, 9), dp(c, 12), dp(c, 9));
                TextView name = new TextView(c);
                name.setText("@" + s.name);
                name.setTextColor(ACCENT);
                name.setTextSize(16);
                name.setTypeface(Ui.medium());
                row.addView(name, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                if (!s.what.isEmpty()) {
                    TextView what = new TextView(c);
                    what.setText(s.what);
                    what.setTextColor(MUTED);
                    what.setTextSize(14);
                    what.setEllipsize(TextUtils.TruncateAt.END);
                    what.setMaxLines(1);
                    LinearLayout.LayoutParams whatSize = new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                    whatSize.leftMargin = dp(c, 12);
                    row.addView(what, whatSize);
                }
                row.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        dialog.dismiss();
                        pick.onPick(s.name);
                    }
                });
                rows.addView(row);
            }
        }
    }

    private Skills() {
    }

    /** Where the skills live in Ubuntu, as the app sees the files. */
    static File dir(Context c) {
        return new File(Ubuntu.rootfs(c), "root/.config/termant/learned/skills");
    }

    /**
     * Every learned skill, in the order of its name. A skill's file holds a few
     * fields before its first ---; only the name and what it is for are kept here.
     */
    static List<Skill> list(Context c) {
        List<Skill> skills = new ArrayList<>();
        File[] files = dir(c).listFiles();
        if (files == null) return skills;
        for (File f : files) {
            if (!f.getName().endsWith(".md")) continue;
            String what = "";
            try (FileInputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[4096];
                int n = in.read(buf);
                if (n > 0) {
                    for (String line : new String(buf, 0, n, StandardCharsets.UTF_8).split("\n")) {
                        if (line.startsWith("---")) break;
                        if (line.startsWith("what: ")) what = line.substring("what: ".length()).trim();
                    }
                }
            } catch (Exception e) {
                // not readable: the skill is still offered by its name
            }
            skills.add(new Skill(f.getName().substring(0, f.getName().length() - 3), what));
        }
        Collections.sort(skills, new java.util.Comparator<Skill>() {
            @Override
            public int compare(Skill a, Skill b) {
                return a.name.compareTo(b.name);
            }
        });
        return skills;
    }

    /**
     * The offer over the message box: the skills whose name starts with
     * {@code prefix}, in a sheet that rises from the bottom. The keyboard stays up
     * while it is open, so the name can be typed on.
     */
    static Sheet offer(Context c, String prefix, final Pick pick) {
        final int MUTED = Theme.muted(), SURFACE = Theme.surface();
        final float density = c.getResources().getDisplayMetrics().density;
        final android.app.Dialog dialog = new android.app.Dialog(c,
                Theme.isLight() ? R.style.Sheet_Light : R.style.Sheet);

        LinearLayout panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable back = new GradientDrawable();
        back.setColor(SURFACE);
        float r = 20 * density;
        back.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        panel.setBackground(back);

        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 6));
        TextView title = new TextView(c);
        title.setText(R.string.skills_title);
        title.setTextColor(MUTED);
        title.setTextSize(13);
        title.setTypeface(Ui.medium());
        head.addView(title);
        panel.addView(head);

        LinearLayout rows = new LinearLayout(c);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(dp(c, 8), 0, dp(c, 8), dp(c, 10));
        ScrollView scroller = new ScrollView(c);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.addView(rows, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dialog.setContentView(panel);
        dialog.setCanceledOnTouchOutside(true);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setDimAmount(0.35f);
            // the words are still being typed: the keyboard stays up over the sheet
            window.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        }
        dialog.show();
        Sheet sheet = new Sheet(dialog, rows, pick);
        sheet.fill(prefix);
        return sheet;
    }

    private static int dp(Context c, float value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }
}
