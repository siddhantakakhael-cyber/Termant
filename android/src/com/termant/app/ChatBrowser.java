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

/** One in-chat WebView. Manual and agent sessions are never implicitly shared. */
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
    private boolean agentSession, userPaused, loading, reading;
    private long readingGeneration = -1;
    private String agentTurn = "";
    private String status = "LOADING", snapshotJson = "", domPolicy = "";
    private String approvalId = "", approvalKind = "", approvalText = "", approvalLabel = "", approvalTurn = "";
    private BrowserAgent.Result approvalResult;
    private int approvalTarget;
    private long approvalGeneration;
    private final java.util.ArrayList<String> steps = new java.util.ArrayList<>();

    private ChatBrowser(Chat chat, Chat.Message message, String url) { this(chat, message, url, chat.id()); }
    private ChatBrowser(Chat chat, Chat.Message message, String url, String owner) {
        this.chat = new WeakReference<>(chat); this.message = message; this.initial = url; this.conversationId = owner;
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
        if (current != null && current.chat.get() == owner && current.conversationId.equals(id)) {
            current.guard.onNavigate(); current.clearApproval(); current.snapshotJson = "";
            if (current.agentSession) { current.userPaused = true; current.status = "PAUSED"; }
            current.changed();
        }
    }
    static ChatBrowser current() { return current; }
    private void changed() { Chat c = chat.get(); if (c != null) c.changed(); }
    WebView attach(Activity activity) {
        if (activity instanceof BrowserTakeoverActivity) {
            guard.onNavigate(); clearApproval(); snapshotJson = "";
            if (agentSession) { userPaused = true; status = "NEEDS_USER"; changed(); }
            takeover = new WeakReference<>((BrowserTakeoverActivity) activity);
            updateTakeoverTitle();
        }
        return setup(activity);
    }
    private WebView setup(Context context) {
        if (web == null) {
            wrapper = new MutableContextWrapper(context);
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
                    if (current == ChatBrowser.this) {
                        guard.onNavigate(); clearApproval(); snapshotJson = ""; loading = true; reading = false;
                        if (agentSession && !userPaused) status = "LOADING";
                        changed();
                    }
                    BrowserTakeoverActivity a = takeover.get(); if (a != null) a.showLoading();
                }
                @Override public void onReceivedHttpAuthRequest(WebView view, android.webkit.HttpAuthHandler handler,
                        String hostname, String realm) { handler.cancel(); }
                @Override public void onPageFinished(WebView view, String url) {
                    if (current == ChatBrowser.this) {
                        guard.onNavigate(); clearApproval(); snapshotJson = ""; loading = false; reading = false;
                        if (agentSession && !userPaused) status = "READY";
                    }
                    Uri parsed = Uri.parse(url == null ? "" : url);
                    host = parsed.getHost() == null ? "" : parsed.getHost();
                    updateTakeoverTitle();
                    CookieManager.getInstance().flush();
                    changed();
                    view.postDelayed(() -> { if (current == ChatBrowser.this && web == view) capturePreview(); }, 400);
                    if (agentSession && !userPaused && BrowserAgent.active(agentTurn, conversationId, chat.get()))
                        read(conversationId, agentTurn, ignored -> { });
                }
            });
            String url = initial; initial = null; // no persistent copy of the address or query
            web.loadUrl(url);
        } else wrapper.setBaseContext(context);
        if (web.getParent() instanceof ViewGroup) ((ViewGroup) web.getParent()).removeView(web);
        web.onResume();
        return web;
    }
    /** All methods below run on the main looper. The run mapping is best-effort single-user routing. */
    static void agentCommand(TermService service, Chat chat, String owner, String turn,
            java.util.List<String> args, BrowserAgent.Result result) {
        if (args.isEmpty()) { result.done("Browser command missing."); return; }
        String action = args.get(0);
        if ("open".equals(action)) {
            if (args.size() != 2 || !validUrl(args.get(1))) { result.done("Enter an HTTPS URL without embedded credentials."); return; }
            if (current != null) { result.done("Browser busy. Stop the active session first."); return; }
            Conversation conversation = chat.liveConversation(owner);
            if (conversation == null || !conversation.isBusy()) { result.done("Browser task ended."); return; }
            Chat.Message card = new Chat.Message(); card.browserCard = true; card.text = "In-chat browser";
            ChatBrowser session = new ChatBrowser(chat, card, args.get(1), owner); session.agentSession = true; session.agentTurn = turn;
            try {
                java.io.InputStream in = service.getAssets().open("browser/dom-policy.js");
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[4096]; int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
                in.close(); session.domPolicy = new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
                current = session;
                WebView view = session.setup(service);
                view.measure(android.view.View.MeasureSpec.makeMeasureSpec(1024, android.view.View.MeasureSpec.EXACTLY),
                        android.view.View.MeasureSpec.makeMeasureSpec(576, android.view.View.MeasureSpec.EXACTLY));
                view.layout(0, 0, 1024, 576);
                if (!conversation.addAgentBrowserCard(card)) { session.stop(); result.done("Browser task ended."); return; }
                session.addStep("✓ Opened site"); serial++; session.changed(); result.done("Browser opened; use browser read after the page loads.");
            } catch (Exception e) { session.stop(); result.done("Browser could not start."); }
            return;
        }
        ChatBrowser session = current;
        if (session == null || !session.agentSession) { result.done("No agent browser session is open."); return; }
        try { session.guard.requireOwner(owner); }
        catch (IllegalStateException e) { result.done("Browser busy: another conversation owns it."); return; }
        if (!session.agentTurn.equals(turn)) {
            if (BrowserAgent.active(session.agentTurn, owner, chat)) {
                result.done("Browser busy: another task owns it."); return;
            }
            session.agentTurn = turn;
            session.userPaused = true; session.status = "NEEDS_USER"; session.changed();
        }
        if ("stop".equals(action) && args.size() == 1) { session.stop(); result.done("Browser stopped."); return; }
        if (session.userPaused) { result.done("NEEDS_USER: use Take Over and then Resume Agent."); return; }
        if (session.reading) { result.done("Browser page is being checked; try read again."); return; }
        if (!session.approvalId.isEmpty()) { result.done("Waiting for user approval in the browser card."); return; }
        if (session.loading) {
            if ("read".equals(action) && args.size() == 1) session.readWhenReady(owner, turn, result);
            else result.done("Browser page is loading; try read again.");
            return;
        }
        if ("read".equals(action) && args.size() == 1) { session.read(owner, turn, result); return; }
        if ("back".equals(action) && args.size() == 1) {
            session.guard.onNavigate(); session.snapshotJson = "";
            if (session.web.canGoBack()) { session.web.goBack(); session.addStep("✓ Went back"); }
            result.done("Browser back requested."); return;
        }
        if ("scroll".equals(action) && args.size() == 2 && ("up".equals(args.get(1)) || "down".equals(args.get(1)))) {
            session.guard.onNavigate(); session.snapshotJson = "";
            session.web.scrollBy(0, ("down".equals(args.get(1)) ? 1 : -1) * Math.max(100, session.web.getHeight() * 3 / 4));
            session.addStep("✓ Scrolled"); session.capturePreview(); result.done("Browser scrolled; read again."); return;
        }
        if (("click".equals(action) && args.size() == 3) || ("type".equals(action) && args.size() >= 4)) {
            try {
                int id = Integer.parseInt(args.get(1)); long gen = Long.parseLong(args.get(args.size() - 1));
                session.guard.requireSnapshot(owner, gen);
                if (session.snapshotJson.isEmpty()) { result.done("Browser snapshot is stale; read again."); return; }
                org.json.JSONObject snap = new org.json.JSONObject(session.snapshotJson);
                org.json.JSONArray elements = snap.getJSONArray("elements");
                if (id < 1 || id > elements.length() || elements.getJSONObject(id - 1).getInt("id") != id) { result.done("Unknown element ID."); return; }
                String value = "";
                if ("type".equals(action)) {
                    StringBuilder text = new StringBuilder();
                    for (int i = 2; i < args.size() - 1; i++) { if (text.length() > 0) text.append(' '); text.append(args.get(i)); }
                    value = text.toString();
                    if (value.length() > 500 || value.matches("(?s).*[\\p{Cntrl}\\p{Cf}].*")) {
                        result.done("Text is too long or contains control characters."); return;
                    }
                }
                String nextApproval = java.util.UUID.randomUUID().toString();
                session.guard.beginApproval(owner, gen, nextApproval);
                session.approvalId = nextApproval;
                session.approvalResult = result; session.approvalTurn = turn;
                session.approvalKind = action; session.approvalText = value; session.approvalTarget = id; session.approvalGeneration = gen;
                org.json.JSONObject target = elements.getJSONObject(id - 1);
                session.approvalLabel = target.optString("tag", "control") + " #" + id
                        + (target.optString("label", "").isEmpty() ? "" : " · " + target.optString("label"));
                session.status = "WAITING_APPROVAL"; session.addStep("● Waiting for approval…");
                serial++; session.changed();
            } catch (Exception e) { result.done("Browser snapshot is stale or invalid; read again."); }
            return;
        }
        result.done("Invalid browser command.");
    }
    /** A cancelled load can omit onPageFinished. Only recover a complete, unchanged HTTPS document. */
    private void readWhenReady(String owner, String turn, BrowserAgent.Result result) {
        final long generation = guard.pageGeneration(owner);
        final String url = web.getUrl();
        if (!validUrl(url)) { result.done("Browser page is loading; try read again."); return; }
        reading = true; readingGeneration = generation;
        web.evaluateJavascript("(function(){return document.readyState === 'complete' && location.href === "
                + org.json.JSONObject.quote(url) + ";})()", ready -> {
            if (readingGeneration == generation) reading = false;
            try {
                guard.requireSnapshot(owner, generation);
                if (current != this || userPaused || !result.active() || !BrowserAgent.active(turn, owner, chat.get())
                        || !url.equals(web.getUrl()) || !"true".equals(ready)) {
                    result.done("Browser page is loading; try read again."); return;
                }
                loading = false; status = "READY"; read(owner, turn, result);
            } catch (IllegalStateException e) { result.done("Browser changed; read again."); }
        });
    }
    private void read(String owner, String turn, BrowserAgent.Result result) {
        if (reading) { result.done("Browser is busy; try again."); return; }
        guard.onNavigate(); snapshotJson = ""; reading = true;
        final long generation = guard.pageGeneration(owner);
        readingGeneration = generation;
        String js = "(function(){" + domPolicy + ";var p=window.TermantExperimentalDomPolicy;"
                + "var s=p.snapshot(document,window.getComputedStyle.bind(window));"
                + "return {snapshot:s,fingerprint:JSON.stringify(s),origin:p.redactUrl(location.href),title:p.clean(document.title)};})()";
        web.evaluateJavascript(js, raw -> {
            if (readingGeneration == generation) reading = false;
            if (current != this || !BrowserAgent.active(turn, owner, chat.get())) { result.done("Browser task ended."); return; }
            try {
                guard.requireSnapshot(owner, generation);
                org.json.JSONObject value = new org.json.JSONObject(raw), snap = value.getJSONObject("snapshot");
                if (!"READY".equals(snap.optString("status"))) {
                    userPaused = true; status = "NEEDS_USER"; snapshotJson = ""; addStep("● Waiting for you to take over");
                    org.json.JSONObject paused = new org.json.JSONObject();
                    paused.put("origin", ""); paused.put("title", ""); paused.put("pageGeneration", generation);
                    paused.put("status", "NEEDS_USER"); paused.put("elements", new org.json.JSONArray());
                    serial++; changed(); result.done(paused.toString()); return;
                }
                snapshotJson = value.getString("fingerprint");
                org.json.JSONArray source = snap.getJSONArray("elements"), safe = new org.json.JSONArray();
                if (source.length() > 100) throw new IllegalArgumentException("too many controls");
                for (int i = 0; i < source.length(); i++) {
                    org.json.JSONObject item = source.getJSONObject(i);
                    String tag = item.optString("tag", ""), type = item.optString("type", "");
                    if (item.optInt("id", 0) != i + 1 || !tag.matches("a|button|input|textarea|select")
                            || !(type.isEmpty() || type.matches("text|email|search|tel|url|number|checkbox|radio|submit|button|reset|image|date|time|range|color|file")))
                        throw new IllegalArgumentException("invalid control");
                    org.json.JSONObject filtered = new org.json.JSONObject();
                    filtered.put("id", i + 1); filtered.put("tag", tag); filtered.put("type", type);
                    filtered.put("label", safeText(item.optString("label", ""))); filtered.put("sensitive", item.optBoolean("sensitive", true));
                    safe.put(filtered);
                }
                String origin = value.optString("origin", "");
                if (!origin.matches("https://[A-Za-z0-9.:-]{1,200}/")) origin = "";
                org.json.JSONObject answer = new org.json.JSONObject();
                answer.put("origin", origin); answer.put("title", safeText(value.optString("title", "")));
                answer.put("pageGeneration", generation); answer.put("status", "READY"); answer.put("elements", safe);
                status = "READY"; capturePreview(); result.done(answer.toString());
            } catch (Exception e) { snapshotJson = ""; result.done("Browser changed; read again."); }
        });
    }
    /** Page-provided text is untrusted. Never return control characters, obvious credentials, codes or opaque strings. */
    private static String safeText(String text) {
        String s = text == null ? "" : text.replaceAll("[\\p{Cntrl}|]", " ").trim();
        if (s.matches("(?is).*(password|passcode|otp|token|secret|authorization|bearer|api.?key|पासवर्ड|ओटीपी).*" )
                || s.matches("(?s).*[0-9]{4,}.*") || s.matches("(?is).*[a-z0-9_-]{20,}.*")) return "";
        int count = s.codePointCount(0, s.length());
        return count > 80 ? s.substring(0, s.offsetByCodePoints(0, 80)) : s;
    }
    private void addStep(String step) {
        steps.add(step); if (steps.size() > 5) steps.remove(0); serial++; changed();
    }
    static boolean agent(Chat.Message m) { return active(m) && current.agentSession; }
    static String agentStatus(Chat.Message m) { return agent(m) ? current.status : ""; }
    static java.util.List<String> agentSteps(Chat.Message m) { return agent(m) ? new java.util.ArrayList<>(current.steps) : java.util.Collections.emptyList(); }
    static boolean approvalPending(Chat.Message m) { return agent(m) && !current.approvalId.isEmpty(); }
    static String approvalPrompt(Chat.Message m) {
        if (!approvalPending(m)) return "";
        return ("click".equals(current.approvalKind) ? "Allow click on " : "Allow typing into ")
                + current.approvalLabel + "?"
                + ("type".equals(current.approvalKind) ? "\nText to type:\n“" + current.approvalText + "”" : "");
    }
    private void clearApproval() {
        BrowserAgent.Result pending = approvalResult; approvalResult = null;
        approvalId = ""; approvalText = ""; approvalKind = ""; approvalLabel = ""; approvalTurn = "";
        if (pending != null) pending.done("Browser action cancelled.");
    }
    static void cancelRequest(String owner, String turn) {
        ChatBrowser s = current;
        if (s == null || !s.conversationId.equals(owner) || !s.approvalTurn.equals(turn)) return;
        s.guard.onNavigate(); s.clearApproval(); s.snapshotJson = "";
        s.status = "READY"; s.addStep("● Action cancelled");
    }
    static void decide(Chat.Message m, boolean allow) {
        if (!approvalPending(m)) return;
        ChatBrowser s = current;
        String id = s.approvalId, kind = s.approvalKind, text = s.approvalText, expected = s.snapshotJson, turn = s.approvalTurn;
        BrowserAgent.Result pending = s.approvalResult;
        int target = s.approvalTarget; long generation = s.approvalGeneration;
        if (pending == null || !pending.active() || !BrowserAgent.active(turn, s.conversationId, s.chat.get())) {
            s.guard.onNavigate(); s.clearApproval(); s.snapshotJson = ""; s.status = "READY"; s.changed(); return;
        }
        try { if (!s.guard.consumeApproval(s.conversationId, generation, id)) { s.clearApproval(); return; } }
        catch (IllegalStateException e) { s.clearApproval(); s.changed(); return; }
        s.approvalResult = null; s.clearApproval();
        if (!allow) {
            s.guard.onNavigate(); s.snapshotJson = ""; s.status = "READY"; s.addStep("✕ Action denied");
            pending.done("Action denied by the user; it was not executed."); return;
        }
        String js = "(function(){" + s.domPolicy + ";return window.TermantExperimentalDomPolicy.perform(document,"
                + "window.getComputedStyle.bind(window)," + org.json.JSONObject.quote(expected) + ","
                + org.json.JSONObject.quote(kind) + "," + target + "," + org.json.JSONObject.quote(text) + ");})()";
        s.web.evaluateJavascript(js, raw -> {
            if (current != s) { pending.done("Browser stopped; verify the outcome."); return; }
            boolean ok = "\"OK\"".equals(raw);
            try { s.guard.requireSnapshot(s.conversationId, generation); s.guard.onNavigate(); }
            catch (IllegalStateException ignored) { /* a successful click can start navigation */ }
            s.snapshotJson = ""; s.status = s.loading ? "LOADING" : "READY";
            s.addStep(ok ? ("click".equals(kind) ? "✓ Clicked" : "✓ Filled field") : "● Page changed; action not completed");
            s.capturePreview();
            pending.done(ok ? "Action initiated after approval; read again to verify." : "Page changed or action refused; read again.");
            if (!s.loading && !s.userPaused && BrowserAgent.active(s.agentTurn, s.conversationId, s.chat.get()))
                s.read(s.conversationId, s.agentTurn, ignored -> { });
        });
    }
    boolean isAgentSession() { return agentSession; }
    void resumeAgent() {
        if (!agentSession || current != this) return;
        guard.onNavigate(); clearApproval(); snapshotJson = ""; userPaused = false;
        if (web != null) web.onResume();
        status = loading ? "LOADING" : "READY"; addStep("✓ Agent resumed");
        if (!loading && BrowserAgent.active(agentTurn, conversationId, chat.get())) read(conversationId, agentTurn, ignored -> { });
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
        clearApproval(); snapshotJson = ""; userPaused = true; status = "STOPPED";
        BrowserTakeoverActivity activity = takeover.get();
        if (activity != null) activity.finish();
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
