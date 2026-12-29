package com.termant.app;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The card is explicitly manual: no model-accessible DOM or screenshot exists. */
final class BrowserCardView extends LinearLayout {
    BrowserCardView(Context context, Chat.Message message) {
        super(context); setOrientation(VERTICAL); int pad = Ui.dp(context, 12); setPadding(pad, pad, pad, pad);
        GradientDrawable back = Ui.rounded(context, Theme.surface(), 16); back.setStroke(Ui.dp(context, 1), Theme.outline()); setBackground(back);
        boolean active = ChatBrowser.active(message);
        String domain = ChatBrowser.domain(message);
        TextView title = new TextView(context); title.setText((domain.isEmpty() ? "Manual browser" : domain) + (active ? "  ·  Open" : "  ·  Closed"));
        title.setTextColor(Theme.text()); title.setTextSize(15); title.setTypeface(Ui.medium()); addView(title);
        TextView privacy = new TextView(context); privacy.setText("Manual only. Page content and credentials are not shared with the agent.");
        privacy.setTextColor(Theme.muted()); privacy.setTextSize(13); privacy.setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 8)); addView(privacy);
        if (active) {
            LinearLayout buttons = new LinearLayout(context); buttons.setOrientation(HORIZONTAL);
            TextView open = button(context, "Open", true); open.setOnClickListener(v -> ChatBrowser.open(context, message));
            TextView stop = button(context, "Stop", false); stop.setOnClickListener(v -> ChatBrowser.stop(message));
            buttons.addView(open, new LayoutParams(Ui.dp(context, 84), Ui.dp(context, 40)));
            LayoutParams sp = new LayoutParams(Ui.dp(context, 84), Ui.dp(context, 40)); sp.leftMargin = Ui.dp(context, 8); buttons.addView(stop, sp); addView(buttons);
        }
    }
    private static TextView button(Context c, String label, boolean primary) {
        TextView view = new TextView(c); view.setText(label); view.setGravity(Gravity.CENTER);
        view.setTextColor(primary ? Theme.onAccent() : Theme.text());
        view.setBackground(Ui.rounded(c, primary ? Theme.accent() : Theme.surfaceHigh(), 999)); return view;
    }
}
