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
    private static int serial;
    private final WeakReference<Chat> chat;
    final Chat.Message message;
    private final String conversationId;
    private final BrowserSessionGuard guard = new BrowserSessionGuard();
    private String initial;
    private MutableContextWrapper wrapper;
    private WebView web;
    private String host = "";
    private String pageTitle = "";
    private WeakReference<BrowserTakeoverActivity> takeover = new WeakReference<>(null);
    // Ephemeral local-only JPEG; never put it in a message, intent, log, file, or bridge response.
    private byte[] preview;
    private int previewVersion;

    private ChatBrowser(Chat chat, Chat.Message message, String url) {
        this.chat = new WeakReference<>(chat); this.message = message; this.initial = url; this.conversationId = chat.id();
        guard.claim(this.conversationId);
    }
    /** Accept a bare host as HTTPS, but never silently downgrade explicit non-HTTPS URLs. */
    static String normalizeUrl(String value) {
        String address = value == null ? "" : value.trim();
        if (address.isEmpty() || address.matches(".*\\s+.*")) return "";
        if (!address.matches("^[A-Za-z][A-Za-z0-9+.-]*://.*")) {
            // URI-like schemes without // (e.g. javascript:) are not bare hosts.
            if (address.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*")
                    && !address.matches("^[^/:]+:[0-9]+(?:/.*)?$")) return "";
            address = "https://" + address;
        }
        return validUrl(address) ? address : "";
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
        serial++; current.changed();
        open(activity, m);
        return true;
    }
    static boolean active(Chat.Message m) { return current != null && current.message == m; }
    // Never expose a URL or domain in chat/accessibility: a hostname itself may contain a token.
    static String domain(Chat.Message m) { return ""; }
    static byte[] preview(Chat.Message m) { return active(m) ? current.preview : null; }
    static int previewVersion(Chat.Message m) { return active(m) ? current.previewVersion : 0; }
    static int serial() { return serial; }
    static void open(Context context, Chat.Message m) {
        if (!active(m)) return;
        context.startActivity(new Intent(context, BrowserTakeoverActivity.class));
    }
    static void stop(Chat.Message m) { if (active(m)) current.stop(); }
    static void stopForConversation(Chat owner, String id) {
        if (current != null && current.chat.get() == owner && current.conversationId.equals(id)) current.stop();
    }
    static void stopAll() { if (current != null) current.stop(); }
    /** Invalidate page IDs and any future approval when the owning task is cancelled. */
    static void ownerTaskCancelled(Chat owner, String id) {
        if (current != null && current.chat.get() == owner && current.conversationId.equals(id)) current.guard.onNavigate();
    }
    static ChatBrowser current() { return current; }
    private void changed() { Chat c = chat.get(); if (c != null) c.changed(); }
    WebView attach(Activity activity) {
        if (activity instanceof BrowserTakeoverActivity) {
            guard.onNavigate(); // invalidate any agent snapshot and approval before human takeover
            takeover = new WeakReference<>((BrowserTakeoverActivity) activity);
            updateTakeoverTitle();
        }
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
                @Override public void onReceivedTitle(WebView view, String title) {
                    pageTitle = title == null ? "" : title.substring(0, Math.min(title.length(), 120));
                    updateTakeoverTitle();
                }
            });
            web.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    return !validUrl(request.getUrl().toString());
                }
                @Override public boolean shouldOverrideUrlLoading(WebView view, String url) { return !validUrl(url); }
                @Override public void onReceivedSslError(WebView view, android.webkit.SslErrorHandler handler,
                        android.net.http.SslError error) { handler.cancel(); showLoadError("Secure connection failed. Check the address and try again."); }
                @Override public void onReceivedError(WebView view, WebResourceRequest request,
                        android.webkit.WebResourceError error) {
                    if (request.isForMainFrame()) showLoadError("Page load nahi hua. Internet aur address check karke Retry dabayein.");
                }
                @Override public void onReceivedHttpError(WebView view, WebResourceRequest request,
                        android.webkit.WebResourceResponse response) {
                    if (request.isForMainFrame() && response.getStatusCode() >= 400)
                        showLoadError("Website ne page open nahi kiya (HTTP " + response.getStatusCode() + ").");
                }
                @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                    if (current == ChatBrowser.this) guard.onNavigate();
                    BrowserTakeoverActivity a = takeover.get(); if (a != null) a.showLoading();
                }
                @Override public void onReceivedHttpAuthRequest(WebView view, android.webkit.HttpAuthHandler handler,
                        String hostname, String realm) { handler.cancel(); }
                @Override public void onPageFinished(WebView view, String url) {
                    if (current == ChatBrowser.this) guard.onNavigate();
                    Uri parsed = Uri.parse(url == null ? "" : url);
                    host = parsed.getHost() == null ? "" : parsed.getHost();
                    updateTakeoverTitle();
                    CookieManager.getInstance().flush();
                    changed();
                    view.postDelayed(() -> { if (current == ChatBrowser.this && web == view) capturePreview(); }, 400);
                }
            });
            String url = initial; initial = null; // no persistent copy of the address or query
            web.loadUrl(url);
        } else wrapper.setBaseContext(activity);
        if (web.getParent() instanceof ViewGroup) ((ViewGroup) web.getParent()).removeView(web);
        web.onResume();
        return web;
    }
    private void showLoadError(String message) {
        BrowserTakeoverActivity activity = takeover.get();
        if (activity != null) activity.showLoadError(message);
    }
    boolean navigate(String input) {
        String address = normalizeUrl(input);
        if (address.isEmpty() || web == null) return false;
        web.loadUrl(address);
        return true;
    }
    void reload() { if (web != null) web.reload(); }
    private void updateTakeoverTitle() {
        BrowserTakeoverActivity activity = takeover.get();
        if (activity != null) activity.setPageTitle(host, pageTitle);
    }
    /** Captures a local preview only. The secure card surface prevents screenshot/agent capture. */
    private void capturePreview() {
        if (web == null || web.getWidth() <= 0 || web.getHeight() <= 0) return;
        android.graphics.Bitmap bitmap = null;
        try {
            bitmap = android.graphics.Bitmap.createBitmap(320, 180, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
            canvas.drawColor(android.graphics.Color.WHITE);
            float scale = Math.min(320f / web.getWidth(), 180f / web.getHeight());
            canvas.translate((320 - web.getWidth() * scale) / 2f, (180 - web.getHeight() * scale) / 2f);
            canvas.scale(scale, scale); web.draw(canvas);
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            if (bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 45, bytes)) {
                preview = bytes.toByteArray(); previewVersion++; serial++; changed();
            }
        } catch (RuntimeException | OutOfMemoryError ignored) {
            preview = null; previewVersion++; serial++; changed();
        } finally { if (bitmap != null) bitmap.recycle(); }
    }
    void detach(Activity activity) {
        if (web == null || takeover.get() != activity) return;
        capturePreview();
        takeover.clear();
        if (web.getParent() instanceof ViewGroup) ((ViewGroup) web.getParent()).removeView(web);
        web.onPause();
        CookieManager.getInstance().flush();
        if (wrapper != null) wrapper.setBaseContext(activity.getApplicationContext());
    }
    void back() { if (web != null && web.canGoBack()) web.goBack(); }
    boolean canGoBack() { return web != null && web.canGoBack(); }
    void stop() {
        guard.cancelAll();
        if (current == this) current = null;
        initial = null; host = ""; pageTitle = ""; takeover.clear(); preview = null; previewVersion++; serial++;
        if (web != null) {
            if (web.getParent() instanceof ViewGroup) ((ViewGroup) web.getParent()).removeView(web);
            web.stopLoading(); web.setWebChromeClient(null); web.setWebViewClient(new WebViewClient()); web.destroy(); web = null;
        }
        wrapper = null;
        CookieManager.getInstance().flush();
        changed();
    }
}
