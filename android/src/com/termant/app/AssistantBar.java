package com.termant.app;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Explicitly started assistant UI. Constructing it never opens the microphone. */
final class AssistantBar {
    private AssistantBar() { }
    static View create(Context c, Runnable start, Runnable close) {
        float density = c.getResources().getDisplayMetrics().density;
        int pad = Math.round(10 * density);
        LinearLayout bar = new LinearLayout(c);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(pad, 0, pad, 0);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xe61f2c34);
        background.setCornerRadius(28 * density);
        background.setStroke(Math.max(1, Math.round(density)), 0x9900a884);
        bar.setBackground(background);
        TextView name = new TextView(c);
        name.setText(R.string.assistant_bar_name);
        name.setTextColor(0xffe9edef);
        name.setTextSize(15);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView go = new TextView(c);
        go.setText(CallActivity.isCallLive() ? R.string.assistant_return_call : R.string.assistant_start_live);
        go.setTextColor(0xffffffff);
        go.setTextSize(14);
        go.setGravity(Gravity.CENTER);
        go.setPadding(pad, 0, pad, 0);
        go.setBackground(Ui.rounded(c, 0xff008069, 20));
        go.setOnClickListener(v -> start.run());
        bar.addView(go, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(44 * density)));
        TextView dismiss = new TextView(c);
        dismiss.setText("×"); dismiss.setTextSize(24); dismiss.setTextColor(0xffe9edef);
        dismiss.setGravity(Gravity.CENTER); dismiss.setContentDescription(c.getString(R.string.close));
        dismiss.setOnClickListener(v -> close.run());
        bar.addView(dismiss, new LinearLayout.LayoutParams(Math.round(44 * density), Math.round(48 * density)));
        return bar;
    }
}
