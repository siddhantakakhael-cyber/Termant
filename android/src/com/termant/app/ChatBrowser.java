package com.termant.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.MutableContextWrapper;
import android.net.Uri;
import android.os.Looper;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.lang.ref.WeakReference;

/** A deliberately manual-only browser. No DOM, page images or credentials are exposed to the agent. */
final class ChatBrowser {
    private static ChatBrowser current;
    private final WeakReference<Chat> chat;
    final Chat.Message message;
    private final String conversationId;
    private String initial;
    private MutableContextWrapper wrapper;
    private WebView web;
    private String host = "";

    private ChatBrowser(Chat chat, Chat.Message message, String url) {
        this.chat = new WeakReference<>(chat); this.message = message; this.initial = url; this.conversationId = chat.id();
    }
    static boolean validUrl(String value) {
        try {
            Uri uri = Uri.parse(value == null ? "" : value.trim());
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.isHierarchical()
                    && uri.getHost() != null && !uri.getHost().isEmpty() && uri.getUserInfo() == null;
        } catch (Exception e) { return false; }
    }
    static boolean begin(Activity activity, Chat chat, String url) {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("main thread only");
        if (chat == null || !validUrl(url) || !chat.activeTasks().isEmpty()) return false;
        Chat.Message m = new Chat.Message();
        m.text = "Manual browser (the agent cannot read or control this page).";
        m.browserCard = true;
        if (!chat.addBrowserCard(m)) return false;
        if (current != null) current.stop();
        current = new ChatBrowser(chat, m, url.trim());
        open(activity, m);
        return true;
    }
    static boolean active(Chat.Message m) { return current != null && current.message == m; }
    static String domain(Chat.Message m) { return active(m) ? current.host : ""; }
    static void open(Context context, Chat.Message m) {
        if (!active(m)) return;
        context.startActivity(new Intent(context, BrowserTakeoverActivity.class));
    }
    static void stop(Chat.Message m) { if (active(m)) current.stop(); }
    static void stopForConversation(Chat owner, String id) {
        if (current != null && current.chat.get() == owner && current.conversationId.equals(id)) current.stop();
    }
    static void stopAll() { if (current != null) current.stop(); }
    static ChatBrowser current() { return current; }
    private void changed() { Chat c = chat.get(); if (c != null) c.changed(); }
    WebView attach(Activity activity) {
        if (web == null) {
            wrapper = new MutableContextWrapper(activity);
            web = new WebView(wrapper);
            web.getSettings().setJavaScriptEnabled(true);
            web.getSettings().setDomStorageEnabled(true);
            web.getSettings().setAllowFileAccess(false);
            web.getSettings().setAllowContentAccess(false);
            web.getSettings().setSaveFormData(false);
            if (android.os.Build.VERSION.SDK_INT >= 26)
                web.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            web.getSettings().setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            CookieManager.getInstance().setAcceptCookie(true);
            web.setWebChromeClient(new WebChromeClient() {
                @Override public void onPermissionRequest(android.webkit.PermissionRequest request) { request.deny(); }
                @Override public boolean onConsoleMessage(android.webkit.ConsoleMessage message) { return true; }
            });
            web.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    return !validUrl(request.getUrl().toString());
                }
                @Override public boolean shouldOverrideUrlLoading(WebView view, String url) { return !validUrl(url); }
                @Override public void onReceivedSslError(WebView view, android.webkit.SslErrorHandler handler,
                        android.net.http.SslError error) { handler.cancel(); }
                @Override public void onReceivedHttpAuthRequest(WebView view, android.webkit.HttpAuthHandler handler,
                        String hostname, String realm) { handler.cancel(); }
                @Override public void onPageFinished(WebView view, String url) {
                    Uri parsed = Uri.parse(url == null ? "" : url);
                    host = parsed.getHost() == null ? "" : parsed.getHost();
                    CookieManager.getInstance().flush();
                    changed();
                }
            });
            String url = initial; initial = null; // no persistent copy of the address or query
            web.loadUrl(url);
        } else wrapper.setBaseContext(activity);
        if (web.getParent() instanceof ViewGroup) ((ViewGroup) web.getParent()).removeView(web);
        web.onResume();
        return web;
    }
    void detach(Activity activity) {
        if (web == null) return;
        if (web.getParent() instanceof ViewGroup) ((ViewGroup) web.getParent()).removeView(web);
        web.onPause();
        CookieManager.getInstance().flush();
        if (wrapper != null) wrapper.setBaseContext(activity.getApplicationContext());
    }
    void back() { if (web != null && web.canGoBack()) web.goBack(); }
    boolean canGoBack() { return web != null && web.canGoBack(); }
    void stop() {
        if (current == this) current = null;
        initial = null; host = "";
        if (web != null) {
            if (web.getParent() instanceof ViewGroup) ((ViewGroup) web.getParent()).removeView(web);
            web.stopLoading(); web.setWebChromeClient(null); web.setWebViewClient(new WebViewClient()); web.destroy(); web = null;
        }
        wrapper = null;
        CookieManager.getInstance().flush();
        changed();
    }
}
