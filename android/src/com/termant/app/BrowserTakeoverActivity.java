package com.termant.app;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.Toast;
import android.webkit.WebView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Human-only WebView. Page content is not captured or routed to Termant's agent. */
public final class BrowserTakeoverActivity extends Activity {
    private static volatile boolean visible;
    private ChatBrowser session;
    private boolean heldWake;
    private boolean resumeRequested;
    private TextView title;
    private TextView errorText;
    private LinearLayout errorBar;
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
        if (session.isAgentSession()) {
            TextView resume = new TextView(this); resume.setText("Resume Agent"); resume.setTextColor(Theme.text()); resume.setGravity(Gravity.CENTER);
            resume.setOnClickListener(v -> { resumeRequested = true; finish(); });
            bar.addView(resume, new LinearLayout.LayoutParams(Ui.dp(this, 110), Ui.dp(this, 40)));
        }
        root.addView(bar);
        LinearLayout addressBar = new LinearLayout(this);
        addressBar.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 8));
        addressBar.setGravity(Gravity.CENTER_VERTICAL);
        EditText address = new EditText(this); address.setSingleLine(true);
        address.setTextColor(Theme.text()); address.setHintTextColor(Theme.muted()); address.setTextSize(14);
        address.setHint("Website address (HTTPS)");
        address.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        address.setBackground(Ui.rounded(this, Theme.surfaceHigh(), 12));
        address.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        addressBar.addView(address, new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1));
        TextView go = new TextView(this); go.setText("Go"); go.setGravity(Gravity.CENTER);
        go.setTextColor(Theme.onAccent()); go.setBackground(Ui.rounded(this, Theme.accent(), 12));
        LinearLayout.LayoutParams goSize = new LinearLayout.LayoutParams(Ui.dp(this, 60), Ui.dp(this, 44)); goSize.leftMargin = Ui.dp(this, 8);
        addressBar.addView(go, goSize); root.addView(addressBar);
        View.OnClickListener navigate = v -> {
            if (session == null || !session.navigate(address.getText().toString())) {
                address.setError("Valid HTTPS address dalein"); return;
            }
            address.setText(""); address.clearFocus();
            android.view.inputmethod.InputMethodManager keyboard = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(address.getWindowToken(), 0);
        };
        go.setOnClickListener(navigate);
        address.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO) { navigate.onClick(go); return true; }
            return false;
        });
        errorBar = new LinearLayout(this); errorBar.setGravity(Gravity.CENTER_VERTICAL);
        errorBar.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        errorText = new TextView(this); errorText.setTextColor(Theme.text()); errorText.setTextSize(13);
        errorBar.addView(errorText, new LinearLayout.LayoutParams(0, -2, 1));
        TextView retry = new TextView(this); retry.setText("Retry"); retry.setTextColor(Theme.accent());
        retry.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        retry.setOnClickListener(v -> { if (session != null) session.reload(); });
        errorBar.addView(retry); errorBar.setVisibility(View.GONE); root.addView(errorBar);
        try { WebView browser = session.attach(this); root.addView(browser, new LinearLayout.LayoutParams(-1, 0, 1)); }
        catch (RuntimeException e) {
            if (session != null) session.stop();
            Toast.makeText(this, "Browser start nahi hua. Android System WebView check karein.", Toast.LENGTH_LONG).show();
            finish(); return;
        }
        setContentView(root);
    }
    void showLoading() { if (errorBar != null) errorBar.setVisibility(View.GONE); }
    void showLoadError(String message) {
        if (errorBar == null) return;
        errorText.setText(message); errorBar.setVisibility(View.VISIBLE);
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
        if (session != null) {
            session.detach(this);
            if (resumeRequested) session.resumeAgent();
        }
        if (heldWake) { TermService service = TermService.get(); if (service != null) service.resumeWake(); }
        super.onDestroy();
    }
    @Override public void onBackPressed() {
        if (session != null && session.canGoBack()) session.back(); else super.onBackPressed();
    }
}
