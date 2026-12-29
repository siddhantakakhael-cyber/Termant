package com.termant.app;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.webkit.WebView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Human-only WebView. Page content is not captured or routed to Termant's agent. */
public final class BrowserTakeoverActivity extends Activity {
    private static volatile boolean visible;
    private ChatBrowser session;
    private boolean heldWake;
    private TextView title;
    static boolean isVisible() { return visible; }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        visible = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        session = ChatBrowser.current();
        if (session == null) { finish(); return; }
        TermService service = TermService.get();
        if (service != null) { service.pauseWake(); heldWake = true; }
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(Theme.bg());
        LinearLayout bar = new LinearLayout(this); bar.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        title = new TextView(this); title.setText("Manual browser · agent has no access"); title.setTextColor(Theme.text()); title.setTextSize(14);
        bar.addView(title, new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1));
        TextView close = new TextView(this); close.setText("Close"); close.setTextColor(Theme.onAccent()); close.setGravity(Gravity.CENTER);
        close.setBackground(Ui.rounded(this, Theme.accent(), 999)); close.setContentDescription("Close manual browser");
        close.setOnClickListener(v -> finish()); bar.addView(close, new LinearLayout.LayoutParams(Ui.dp(this, 72), Ui.dp(this, 40)));
        root.addView(bar);
        try { WebView browser = session.attach(this); root.addView(browser, new LinearLayout.LayoutParams(-1, 0, 1)); }
        catch (RuntimeException e) { session.stop(); finish(); return; }
        setContentView(root);
    }
    // Kept only inside this FLAG_SECURE window, never put in chat or sent to the agent.
    void setPageTitle(String host, String pageTitle) {
        if (title == null) return;
        String domain = host == null || host.isEmpty() ? "Manual browser" : host;
        String name = pageTitle == null || pageTitle.isEmpty() ? "" : "\n" + pageTitle;
        title.setText(domain + name); title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
    }
    @Override protected void onStart() { super.onStart(); visible = true; }
    @Override protected void onStop() { visible = false; super.onStop(); }
    @Override protected void onDestroy() {
        visible = false;
        if (session != null) session.detach(this);
        if (heldWake) { TermService service = TermService.get(); if (service != null) service.resumeWake(); }
        super.onDestroy();
    }
    @Override public void onBackPressed() {
        if (session != null && session.canGoBack()) session.back(); else super.onBackPressed();
    }
}
