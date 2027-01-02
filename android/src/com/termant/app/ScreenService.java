package com.termant.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Screen control ("Accessibility control"): lets the `phone` command, and
 * through it the AI agent, read what is on the screen and tap, type and
 * swipe in any app, the way a person would.
 *
 * Android keeps this off until the user turns it on by hand in Settings →
 * Accessibility. It does nothing by itself: it only acts when a
 * `phone screen|tap|type|swipe|key` command arrives, or when the call's
 * Screen button asks for its live view of the screen. It refuses to type
 * into password boxes, and Android hides what is typed there.
 */
public final class ScreenService extends AccessibilityService {
    private static volatile ScreenService instance;
    private ScreenPointer pointer;

    /** The running service, or null while screen control is off. */
    static ScreenService get() {
        return instance;
    }

    /** Whether the user has turned screen control on in Android's settings. */
    static boolean isOn(Context c) {
        if (instance != null) return true;
        String enabled = Settings.Secure.getString(c.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null) return false;
        String mine = new ComponentName(c, ScreenService.class).flattenToString();
        String mineShort = new ComponentName(c, ScreenService.class).flattenToShortString();
        for (String one : enabled.split(":")) {
            if (one.equalsIgnoreCase(mine) || one.equalsIgnoreCase(mineShort)) return true;
        }
        return false;
    }

    static final String OFF = "Screen control is off. Ask the user to turn it on: "
            + "Termant \u2192 Settings \u2192 Screen control. Do not try another way.";

    @Override
    protected void onServiceConnected() {
        instance = this;
        android.util.Log.i("Termant", "screen control: on");
        TermService.pokeSurfaces();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        liveStop(); // the call's frame loop goes with the service
        if (pointer != null) pointer.close();
        clearSnapshot();
        instance = null;
        android.util.Log.i("Termant", "screen control: off");
        TermService.pokeSurfaces();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        liveStop();
        if (pointer != null) pointer.close();
        clearSnapshot();
        instance = null;
        super.onDestroy();
    }

    // ------------------------------------------------------------ the call's live view

    // The call's own window on the screen: the newest picture, kept here so
    // the call page can pull it without waiting. Android allows one screenshot
    // a second, so the loop asks a little slower than that, and only while the
    // Screen button on the call screen is on.
    private static volatile byte[] liveJpeg;
    private static volatile long liveAt;   // uptime of the newest frame
    private static volatile int liveFw, liveFh; // the frame's own size, as sent
    private static volatile int liveSw, liveSh; // the screen's real size
    private static volatile String liveErr = "";
    private Thread liveThread;
    private volatile boolean liveOn;

    /** Starts the call's frame loop. The answer is JSON, for the call page. */
    static String liveStart() {
        final ScreenService s = instance;
        if (s == null) {
            return "{\"ok\":0,\"err\":\"Screen control off hai — Termant → Settings → Screen control on karo\"}";
        }
        if (Build.VERSION.SDK_INT < 30) {
            return "{\"ok\":0,\"err\":\"screen share Android 11 ya usse naye par chalta hai\"}";
        }
        synchronized (s) {
            if (!s.liveOn) {
                s.liveOn = true;
                liveErr = "";
                s.liveThread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        s.liveLoop();
                    }
                }, "screen-live");
                s.liveThread.start();
            }
        }
        return "{\"ok\":1}";
    }

    /** The call no longer needs the screen: the loop stops, the frame goes. */
    static void liveStop() {
        ScreenService s = instance;
        if (s != null) {
            synchronized (s) {
                s.liveOn = false;
                if (s.liveThread != null) {
                    try {
                        s.liveThread.interrupt();
                    } catch (Exception e) {
                        // it was already still
                    }
                    s.liveThread = null;
                }
            }
        }
        liveJpeg = null;
        liveAt = 0;
        liveErr = "";
    }

    /**
     * The newest frame as JSON: the picture (base64), its own size, and the
     * screen's real size — the page maps the model's taps from one to the
     * other. No frame yet says wait; a screen that forbids pictures says why.
     */
    static String liveFrame() {
        ScreenService current = instance;
        if (current == null) {
            return "{\"ok\":0,\"gone\":1,\"err\":\"Screen control band ho gaya\"}";
        }
        if (current.isScreenBlocked()) {
            liveJpeg = null;
            return "{\"ok\":0,\"err\":\"screen unavailable or protected\"}";
        }
        byte[] jpeg = liveJpeg;
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            if (jpeg == null) {
                if (!liveErr.isEmpty()) {
                    o.put("ok", 0);
                    o.put("err", liveErr);
                } else {
                    o.put("ok", 1);
                    o.put("wait", 1); // the first frame is still being taken
                }
                return o.toString();
            }
            o.put("ok", 1);
            o.put("fw", liveFw);
            o.put("fh", liveFh);
            o.put("sw", liveSw);
            o.put("sh", liveSh);
            o.put("at", liveAt);
            // the picture goes last: a reader that sees it sees the sizes before it
            o.put("jpeg", android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP));
            return o.toString();
        } catch (Exception e) {
            return "{\"ok\":0,\"err\":\"screen ka frame nahi ban paya\"}";
        }
    }

    /**
     * Takes a picture about every 1.3 seconds while the call shares the
     * screen and keeps only the newest. A screen that forbids pictures (a
     * bank, a secret field) leaves the last frame be and says so; when the
     * user leaves that screen the frames start again by themselves.
     */
    private void liveLoop() {
        while (liveOn) {
            try {
                AccessibilityNodeInfo before = safeRoot();
                String packageBefore = String.valueOf(before.getPackageName());
                Bitmap big = ScreenPicture.take(this);
                AccessibilityNodeInfo after = root();
                if (!liveOn || blocked(after) || !packageBefore.equals(String.valueOf(after.getPackageName()))) {
                    big.recycle();
                    throw new PhoneBridge.Refused("Screen changed or became protected; frame discarded.");
                }
                int sw = big.getWidth(), sh = big.getHeight();
                float scale = Math.min(1f, 640f / sw); // one frame's tokens stay small
                Bitmap frame = scale < 1f
                        ? Bitmap.createScaledBitmap(big, Math.round(sw * scale), Math.round(sh * scale), true)
                        : big;
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                frame.compress(Bitmap.CompressFormat.JPEG, 45, out);
                int fw = frame.getWidth(), fh = frame.getHeight();
                if (frame != big) frame.recycle();
                big.recycle();
                liveFw = fw;
                liveFh = fh;
                liveSw = sw;
                liveSh = sh;
                liveErr = "";
                liveAt = android.os.SystemClock.uptimeMillis();
                liveJpeg = out.toByteArray(); // newest, and last: a reader sees the sizes above
            } catch (Exception e) {
                liveJpeg = null; // never continue sharing an older frame after an error
                if (!liveOn) return;
                String why = e.getMessage() == null ? e.toString() : e.getMessage();
                liveErr = "screen ki tasveer nahi aa rahi: " + why;
            }
            try {
                Thread.sleep(1300);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    // Only event timing/generation is retained, never screen contents.
    private final ScreenEventMonitor screenEvents =
            new ScreenEventMonitor(android.os.SystemClock::uptimeMillis);

    long screenEventGeneration() { return screenEvents.generation(); }

    boolean awaitScreenEvent(long generation, long deadline) throws InterruptedException {
        return screenEvents.await(generation, deadline);
    }

    // The newest small picture of the screen, as the agent last saw it: the chat
    // shows it while the screen is worked. It never adds a picture of its own —
    // one a second is all Android allows, and the agent's own reads keep coming.
    private static volatile byte[] previewJpeg;
    private static volatile long previewAt;

    /** The newest picture of the screen as a small JPEG, or null until the first read. */
    static byte[] preview() {
        return previewJpeg;
    }

    /** When the newest picture was taken (uptime), for a stale check. */
    static long previewAt() {
        return previewAt;
    }

    /** Remembers a small copy of a screen picture, beside the big one the agent reads. */
    private static void rememberPreview(Bitmap big) {
        try {
            int w = big.getWidth();
            int h = big.getHeight();
            if (w < 64 || h < 64) return;
            float scale = Math.min(1f, 420f / w);
            Bitmap small = Bitmap.createScaledBitmap(big, Math.round(w * scale), Math.round(h * scale), true);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            small.compress(Bitmap.CompressFormat.JPEG, 60, out);
            if (small != big) small.recycle();
            previewJpeg = out.toByteArray();
            previewAt = android.os.SystemClock.uptimeMillis();
        } catch (Exception e) {
            // the agent's read goes on without a preview
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // nothing is watched or recorded; only the moment is noted, so an action
        // can tell a screen that is still moving from one that has arrived
        int t = event.getEventType();
        // state and content changes (any API), plus the window-list change
        // (0x400000, API 29 and up; earlier phones simply never send it)
        if (t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || t == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                || t == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            screenEvents.signal();
        }
    }

    /**
     * Waits until the screen stops changing, for at most {@code capMs}. A fixed
     * delay either guesses the screen wrong or waits past it; a moving screen
     * says so itself.
     */
    String settle(long capMs) throws InterruptedException {
        ScreenEventMonitor.Result result = screenEvents.settle(capMs, 250);
        return !result.quiet && result.changed
                ? "still moving after " + Math.max(0, capMs) + " ms"
                : "settled in " + result.elapsed + " ms";
    }

    /** Wait for a visible change after an action, then a quiet interval, within one budget. */
    String settleAfter(int before, long capMs) throws InterruptedException {
        ScreenEventMonitor.Result result = screenEvents.settleAfter(before, capMs, 250, this::screenHash);
        if (!result.changed) return "no visible change observed within " + result.elapsed + " ms; it may still change";
        return result.quiet ? "quiet for 250 ms after a change; it may still change"
                : "screen changed; still settling after " + result.elapsed + " ms";
    }

    @Override
    public void onInterrupt() {
    }

    /** Turns screen control off again (the user can turn it back on in Android's settings). */
    void turnOff() {
        if (Build.VERSION.SDK_INT >= 24) disableSelf();
    }

    // ------------------------------------------------------------ reading

    /** The items of the last description, so that "tap 7" finds item 7 again. */
    private final List<Rect> items = new ArrayList<>();
    private final List<String> labels = new ArrayList<>();
    // Keep both accessibility text and description for the approval policy.
    private final List<String> safetyLabels = new ArrayList<>();
    private final List<Boolean> contextItems = new ArrayList<>();
    private final List<Boolean> commitItems = new ArrayList<>();
    private final List<Boolean> editableItems = new ArrayList<>();
    private int itemsHash;

    private synchronized void clearSnapshot() {
        items.clear();
        labels.clear();
        safetyLabels.clear();
        contextItems.clear();
        commitItems.clear();
        editableItems.clear();
        itemsHash = 0;
        previewJpeg = null;
        previewAt = 0;
    }

    private static String str(CharSequence s) {
        return s == null ? "" : s.toString().replaceAll("\\s+", " ").trim();
    }

    private static String shorten(String s, int max) {
        return s.length() > max ? s.substring(0, max - 1) + "\u2026" : s;
    }

    private Point size() {
        Point p = new Point();
        ((WindowManager) getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealSize(p);
        return p;
    }

    private String appName(CharSequence pkg) {
        if (pkg == null) return "?";
        try {
            PackageManager pm = getPackageManager();
            return str(pm.getApplicationLabel(pm.getApplicationInfo(pkg.toString(), 0)));
        } catch (Exception e) {
            return pkg.toString();
        }
    }

    /**
     * Android hands out what it remembers of a screen, and it only forgets
     * when it is told about changes, which this service does not listen to
     * (it watches nothing). So ask it to forget before every look, or a page
     * that was scrolled would be described as it was before.
     */
    private void forget() {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                clearCache();
            } else {
                android.accessibilityservice.AccessibilityServiceInfo info = getServiceInfo();
                if (info != null) setServiceInfo(info); // sending the settings again empties the memory too
            }
        } catch (Exception e) {
            // then the look may be a little old
        }
    }

    /** The window in front: the active one, else (a dialog of another app, say) the front-most app window. */
    private AccessibilityNodeInfo front() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null && !isCard(root)) return root;
        try {
            AccessibilityNodeInfo other = null;
            for (android.view.accessibility.AccessibilityWindowInfo w : getWindows()) { // front to back
                if (w.getType() != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r == null || isCard(r)) continue;
                if (w.isActive() || w.isFocused()) return r;
                if (other == null) other = r;
            }
            return other;
        } catch (Exception e) {
            return null;
        }
    }

    /** Termant's own accessibility overlay is not the foreground app. */
    private boolean isCard(AccessibilityNodeInfo root) {
        if (MainActivity.isOnScreen() || !getPackageName().contentEquals(
                root.getPackageName() == null ? "" : root.getPackageName())) return false;
        // Termant may own an accessibility cursor or an application-overlay stop
        // button. Neither is the other app that screen voice is allowed to control.
        return true;
    }

    /** The same, waiting a moment when a screen is just changing over. */
    private AccessibilityNodeInfo root() {
        forget();
        long deadline = android.os.SystemClock.uptimeMillis() + 1500;
        while (true) {
            long generation = screenEvents.generation();
            AccessibilityNodeInfo root = front();
            if (root != null) return root;
            long now = android.os.SystemClock.uptimeMillis();
            if (now >= deadline) return null;
            try {
                screenEvents.await(generation, Math.min(deadline, now + 100));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
    }

    /**
     * What is on the screen, one numbered line per thing that can be read
     * or used: its kind, its words and where its middle is.
     */
    String describe(int limit) {
        return describe(limit, LOOK);
    }

    /** How far a description goes: only what the app tells; or also a picture when that is next to nothing; or always both. */
    static final int LOOK = 0, PICTURE_IF_NEEDED = 1, PICTURE = 2;

    /** Refuse unknown, locked, protected or credential screens; never infer safety from a missing tree. */
    boolean isScreenBlocked() {
        return blocked(front());
    }

    private boolean blocked(AccessibilityNodeInfo root) {
        // Never expose a manual browser takeover page to an accessibility agent.
        if (BrowserTakeoverActivity.isVisible()) return true;
        android.app.KeyguardManager keyguard = (android.app.KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        if (root == null || keyguard == null || keyguard.isKeyguardLocked()) return true;
        CharSequence pkg = root.getPackageName();
        if (pkg == null || Config.screenBlocked(getApplication()).contains(pkg.toString())) return true;
        return hasSecretHint(root, 0);
    }

    private AccessibilityNodeInfo safeRoot() throws PhoneBridge.Refused {
        AccessibilityNodeInfo root = root();
        if (blocked(root)) {
            clearSnapshot();
            throw new PhoneBridge.Refused("Screen unavailable, locked, protected, or showing a secret field. "
                    + "Ask the user to handle it and switch to a safe screen; do not work around this.");
        }
        return root;
    }

    /** Android may mark a password even without a hint; inspect visible editable fields. */
    private static boolean hasSecretHint(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 50 || !n.isVisibleToUser()) return false;
        if (n.isPassword()) return true;
        if (n.isEditable()) {
            CharSequence hint = Build.VERSION.SDK_INT >= 26 ? n.getHintText() : null;
            if (ScreenSafety.secretHint(str(hint)) || ScreenSafety.secretHint(str(n.getContentDescription()))) return true;
        }
        for (int i = 0; i < n.getChildCount(); i++)
            if (hasSecretHint(n.getChild(i), depth + 1)) return true;
        return false;
    }

    // The state of the last look, so a screen that has not moved is not read twice.
    private int lastLookHash = -1;
    private long lastLookMs = 0;

    /** The words of the screen as a number: the same number means the same screen. */
    int screenHash() {
        AccessibilityNodeInfo root = root();
        if (blocked(root)) return 0;
        StringBuilder out = new StringBuilder();
        out.append(root.getPackageName()).append('|');
        hashWalk(root, out, 0);
        return out.toString().hashCode();
    }

    private static void hashWalk(AccessibilityNodeInfo n, StringBuilder out, int depth) {
        if (n == null || depth > 50) return;
        if (!n.isVisibleToUser()) return;
        android.graphics.Rect bounds = new android.graphics.Rect();
        n.getBoundsInScreen(bounds);
        out.append(bounds.toShortString()).append('|').append(n.isEnabled()).append('|');
        CharSequence t = n.getText();
        if (t != null && t.length() > 0) out.append(t).append('|');
        CharSequence d = n.getContentDescription();
        if (d != null && d.length() > 0) out.append(d).append('|');
        for (int i = 0; i < n.getChildCount(); i++) hashWalk(n.getChild(i), out, depth + 1);
    }

    /** The first item that has these words (case does not matter), or null. */
    AccessibilityNodeInfo findNode(String text) throws PhoneBridge.Refused {
        if (text == null || text.trim().isEmpty()) return null;
        AccessibilityNodeInfo root = safeRoot();
        return findNode(root, text.trim().toLowerCase(Locale.ROOT), 0);
    }

    private static AccessibilityNodeInfo findNode(AccessibilityNodeInfo n, String want, int depth) {
        if (n == null || depth > 50 || !n.isVisibleToUser() || !n.isEnabled()) return null;
        String t = str(n.getText()).toLowerCase(Locale.ROOT);
        String d = str(n.getContentDescription()).toLowerCase(Locale.ROOT);
        if (!t.isEmpty() && (t.equals(want) || t.contains(want))) return n;
        if (!d.isEmpty() && (d.equals(want) || d.contains(want))) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo hit = findNode(n.getChild(i), want, depth + 1);
            if (hit != null) return hit;
        }
        return null;
    }

    synchronized String describe(int limit, int how) {
        AccessibilityNodeInfo root;
        try { root = safeRoot(); }
        catch (PhoneBridge.Refused e) { return e.getMessage(); }
        clearSnapshot();
        int h = screenHash();
        boolean same = h != 0 && h == lastLookHash && android.os.SystemClock.uptimeMillis() - lastLookMs < 20000;
        if (root == null) {
            return "Nothing can be read from the screen right now (it may be off, locked, or showing something protected).";
        }
        StringBuilder out = new StringBuilder();
        Point size = size();
        CharSequence pkg = root.getPackageName();
        out.append("App: ").append(appName(pkg)).append(" (").append(pkg).append("), screen ")
                .append(size.x).append('x').append(size.y).append('\n');
        walk(root, out, limit, 0);
        int told = items.size();
        if (told >= limit) out.append("(more items not listed; swipe to see further)\n");
        if (how == PICTURE) {
            seen(out); // the picture was asked for by name: an unchanged screen is not an answer to it
        } else if (how == PICTURE_IF_NEEDED && told < 3 && Build.VERSION.SDK_INT >= 30) {
            if (same) out.append("(the screen has not changed since the last look, so the picture is skipped)\n");
            else seen(out);
        } else if (told < 3 && Build.VERSION.SDK_INT >= 30) out.append("(the app tells next to nothing; phone screen ocr reads a picture of it)\n");
        if (items.isEmpty()) out.append("(nothing readable here; try: phone swipe up, or phone key back)\n");
        // Numeric targets are valid only for exactly the view we described.
        itemsHash = ScreenSafety.sameSnapshot(h, screenHash()) ? h : 0;
        lastLookHash = h;
        lastLookMs = android.os.SystemClock.uptimeMillis();
        return out.toString();
    }

    // ------------------------------------------------------------ reading a picture of the screen

    /**
     * Adds what Mirage reads in a picture of the screen to the list: each piece
     * of writing gets a number like the other items, so `phone tap N` works on it.
     */
    private void seen(StringBuilder out) {
        try {
            Bitmap picture = picture();
            Mirage.Reading reading;
            try {
                reading = Mirage.read(this, picture);
            } finally {
                picture.recycle();
            }
            if (reading.pieces.isEmpty()) {
                out.append("(a picture of the screen was read too: no writing found in it)\n");
                return;
            }
            out.append("Read from a picture of the screen by Mirage (").append(reading.parts).append(" parts, ")
                    .append(String.format(Locale.ROOT, "%.1f", reading.ms / 1000.0)).append(" s). The places are right; ")
                    .append("letters can be wrong (O/0, l/1, capitals) and only Latin letters are read:\n");
            int shown = 0;
            for (Mirage.Piece p : reading.pieces) {
                if (shown++ >= 120) break;
                items.add(p.box);
                labels.add(p.text);
                safetyLabels.add(p.text);
                contextItems.add(ScreenActionPolicy.contextDependent(p.text));
                commitItems.add(ScreenActionPolicy.needsTapApproval(p.text));
                editableItems.add(false);
                out.append(items.size()).append(". [seen] \"").append(shorten(p.text, 140)).append("\" @")
                        .append(p.box.centerX()).append(',').append(p.box.centerY()).append('\n');
            }
        } catch (Exception e) {
            String why = e.getMessage() == null ? e.toString() : e.getMessage();
            android.util.Log.i("Termant", "mirage: failed: " + why);
            out.append("(a picture of the screen could not be read: ").append(why).append(")\n");
        }
    }

    /** What Mirage sees in a picture of the screen: the scene, the things and where they are, the writing. */
    String look() throws Exception {
        if (isScreenBlocked()) throw new PhoneBridge.Refused("This screen is on the do-not-read list, or a secret field is in front.");
        Bitmap picture = picture();
        try {
            long[] ms = new long[1];
            org.json.JSONObject answer = Mirage.see(this, picture, ms);
            return Look.text(answer, picture.getWidth(), picture.getHeight(), "The screen as a picture", ms[0], "phone",
                    " (phone tap X Y taps there)");
        } finally {
            picture.recycle();
        }
    }

    /** A picture of the whole screen, without Termant's own card. It is never saved. */
    private Bitmap picture() throws Exception {
        AccessibilityNodeInfo before = safeRoot();
        String packageBefore = String.valueOf(before.getPackageName());
        if (Build.VERSION.SDK_INT < 30) throw new java.io.IOException("it needs Android 11 or newer");
        boolean card = (Overlay.isShown() && !MainActivity.isOnScreen()) || LiveCallDock.isShown();
        if (card) showCard(false);
        try {
            if (card) Thread.sleep(250); // allow the overlay to disappear before capture
            Bitmap taken = ScreenPicture.take(this);
            AccessibilityNodeInfo after = root();
            if (blocked(after) || !packageBefore.equals(String.valueOf(after.getPackageName()))) {
                taken.recycle(); clearSnapshot();
                throw new PhoneBridge.Refused("Screen changed or became protected; the picture was discarded.");
            }
            rememberPreview(taken); // the chat's little window shows what the agent is seeing
            return taken;
        } finally {
            if (card) showCard(true);
        }
    }

    private void showCard(final boolean show) {
        main.post(new Runnable() {
            @Override
            public void run() {
                Overlay.setSeen(show);
                LiveCallDock.setSeen(show);
            }
        });
    }

    private void walk(AccessibilityNodeInfo n, StringBuilder out, int limit, int depth) {
        if (n == null || depth > 50 || items.size() >= limit || !n.isVisibleToUser()) return;
        String text = n.isPassword() ? "(hidden)" : str(n.getText());
        String desc = str(n.getContentDescription());
        String label = !text.isEmpty() ? text : desc;
        boolean leafButton = n.isClickable() && n.getChildCount() == 0;
        if (!label.isEmpty() || n.isEditable() || n.isCheckable() || leafButton) {
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (!r.isEmpty()) {
                items.add(r);
                labels.add(label);
                safetyLabels.add(text.isEmpty() ? desc : desc.isEmpty() || desc.equals(text) ? text : text + " " + desc);
                contextItems.add(ScreenActionPolicy.contextDependent(text) || ScreenActionPolicy.contextDependent(desc));
                commitItems.add(!n.isEditable() && (ScreenActionPolicy.needsTapApproval(text) || ScreenActionPolicy.needsTapApproval(desc)));
                editableItems.add(n.isEditable());
                String kind = n.isEditable() ? "input" : n.isCheckable() ? (n.isChecked() ? "switch, on" : "switch, off")
                        : n.isClickable() ? "button" : "text";
                out.append(items.size()).append(". [").append(kind).append("] ");
                out.append(label.isEmpty() ? "(no label)" : '"' + shorten(label, 140) + '"');
                if (!text.isEmpty() && !desc.isEmpty() && !desc.equals(text)) out.append(" (").append(shorten(desc, 60)).append(')');
                if (n.isEditable() && n.isFocused()) out.append(" (typing goes here)");
                if (!n.isEnabled()) out.append(" (greyed out)");
                out.append(" @").append(r.centerX()).append(',').append(r.centerY()).append('\n');
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) walk(n.getChild(i), out, limit, depth + 1);
    }

    // ------------------------------------------------------------ acting

    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());

    /** Termant's card over the app must not catch the agent's own taps: they are meant for what is under it. */
    private final ScreenActionGate actionGate = new ScreenActionGate();

    private boolean gesture(Path path, long ms) throws InterruptedException {
        return gesture(path, ms, null);
    }

    private boolean gesture(Path path, long ms, PreviewGuard guard) throws InterruptedException {
        boolean nested = actionGate.ownedByCurrentThread();
        if (!nested && !actionGate.tryClaim()) return false;
        try {
            if (!Overlay.isShown() && !LiveCallDock.isShown())
                return (guard == null || guard.allowed()) && touch(path, ms);
            setCardAside(true);
            try {
                // Allow Android to apply the overlay's input-window change.
                Thread.sleep(150);
                if (guard != null && !guard.allowed()) return false;
                return touch(path, ms);
            } finally { setCardAside(false); }
        } finally { if (!nested) actionGate.release(); }
    }

    private void setCardAside(final boolean aside) {
        main.post(new Runnable() {
            @Override
            public void run() {
                Overlay.letThrough(aside);
                LiveCallDock.letThrough(aside);
            }
        });
    }

    private boolean touch(Path path, long ms) throws InterruptedException {
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, ms)).build();
        final CountDownLatch done = new CountDownLatch(1);
        final boolean[] ok = {false};
        boolean sent = dispatchGesture(g, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription gestureDescription) {
                ok[0] = true;
                done.countDown();
            }

            @Override
            public void onCancelled(GestureDescription gestureDescription) {
                done.countDown();
            }
        }, null);
        if (!sent) return false;
        done.await(ms + 3000, TimeUnit.MILLISECONDS);
        return ok[0];
    }

    /** Persistent pointer belongs only to the separately enabled screen-voice session. */
    void voicePointer(boolean show) {
        if (!show) {
            if (pointer != null) pointer.close();
            return;
        }
        if (pointer == null) pointer = new ScreenPointer(this);
        pointer.setPinned(true);
        Point screen = size();
        pointer.moveTo(screen.x / 2, screen.y / 2);
    }

    void voicePointerAt(int x, int y) {
        if (pointer != null) { pointer.moveTo(x, y); pointer.clicked(); }
    }

    interface PreviewGuard { boolean allowed(); }

    private String tapAt(int x, int y, String what) throws Exception {
        return tapAt(x, y, what, null);
    }

    private String tapAt(int x, int y, String what, PreviewGuard guard) throws Exception {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
            throw new PhoneBridge.Refused("A screen action cannot wait on the UI thread.");
        if (!actionGate.tryClaim()) throw new PhoneBridge.Refused("Another screen action is in progress.");
        try {
            AccessibilityNodeInfo before = safeRoot();
            String pkg;
            try { pkg = String.valueOf(before.getPackageName()); }
            finally { before.recycle(); }
            Point size = size();
            if (x < 0 || y < 0 || x >= size.x || y >= size.y) {
                throw new PhoneBridge.Refused("That point is outside the screen (" + size.x + "x" + size.y + ").");
            }
            if (guard != null && !guard.allowed()) throw new PhoneBridge.Refused("The target changed or the action was cancelled. Look again with: phone screen");
            if (pointer == null) pointer = new ScreenPointer(this);
            pointer.moveTo(x, y);
            try {
                CountDownLatch cursorReady = new CountDownLatch(1);
                Runnable settled = cursorReady::countDown;
                if (!main.postDelayed(settled, 120)) throw new PhoneBridge.Refused("Pointer unavailable; tap cancelled.");
                try {
                    // The UI thread can be busy processing accessibility events on a
                    // loaded device. Wait for the actual pointer callback, but remain
                    // bounded and fail closed if it never arrives.
                    if (!cursorReady.await(2500, TimeUnit.MILLISECONDS)) {
                        android.util.Log.i("Termant", "screen pointer: UI callback timed out; tap cancelled");
                        throw new PhoneBridge.Refused("Pointer unavailable; tap cancelled.");
                    }
                } finally { main.removeCallbacks(settled); }
                AccessibilityNodeInfo now = safeRoot();
                try {
                    if (!pkg.equals(String.valueOf(now.getPackageName())) || (guard != null && !guard.allowed()))
                        throw new PhoneBridge.Refused("The screen changed or the action was cancelled. Look again with: phone screen");
                } finally { now.recycle(); }
                Path p = new Path();
                p.moveTo(x, y);
                pointer.clicked();
                if (!gesture(p, 60, () -> {
                    try {
                        AccessibilityNodeInfo root = safeRoot();
                        try { return pkg.equals(String.valueOf(root.getPackageName())) && (guard == null || guard.allowed()); }
                        finally { root.recycle(); }
                    } catch (Exception e) { return false; }
                })) throw new PhoneBridge.Refused("The tap did not go through. Look again with: phone screen");
                return "Tapped " + what + " at " + x + "," + y + ".";
            } finally {
                pointer.finish();
            }
        } finally { actionGate.release(); }
    }

    /** Collect actionable nodes under a point, retaining ancestry for overlap checks. */
    private static void pointTargets(AccessibilityNodeInfo node, int x, int y,
            List<ScreenActionPolicy.PointTarget> labels, String path, int depth) {
        if (node == null || depth > 50 || !node.isVisibleToUser() || !node.isEnabled()) return;
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        if (bounds.contains(x, y) && (node.isClickable() || node.isCheckable() || node.isEditable())) {
            String text = str(node.getText()).trim(), desc = str(node.getContentDescription()).trim();
            String combined = text.isEmpty() ? desc : desc.isEmpty() || desc.equals(text) ? text : text + " " + desc;
            boolean editable = node.isEditable();
            labels.add(new ScreenActionPolicy.PointTarget(path, combined, editable,
                    !editable && (ScreenActionPolicy.needsTapApproval(text) || ScreenActionPolicy.needsTapApproval(desc)),
                    !editable && (ScreenActionPolicy.contextDependent(text) || ScreenActionPolicy.contextDependent(desc))));
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { pointTargets(child, x, y, labels, path + "/" + i, depth + 1); }
            finally { child.recycle(); }
        }
    }

    /** Only an explicit confirmation warning makes a generic Yes/OK a commit. */
    private static boolean confirmationScreenContext(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 50 || !node.isVisibleToUser()) return false;
        if (!node.isEditable() && (ScreenActionPolicy.confirmationContext(str(node.getText()))
                || ScreenActionPolicy.confirmationContext(str(node.getContentDescription())))) return true;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { if (confirmationScreenContext(child, depth + 1)) return true; }
            finally { child.recycle(); }
        }
        return false;
    }

    /** Do not inspect editable values: only labels/hints describe a security setting. */
    private static boolean securityScreenContext(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 50 || !node.isVisibleToUser()) return false;
        String text = node.isEditable() ? "" : str(node.getText());
        String hint = Build.VERSION.SDK_INT >= 26 ? str(node.getHintText()) : "";
        if (node.isPassword() || ScreenActionPolicy.securityContext(text)
                || ScreenActionPolicy.securityContext(str(node.getContentDescription()))
                || ScreenActionPolicy.securityContext(hint)) return true;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try { if (securityScreenContext(child, depth + 1)) return true; }
            finally { child.recycle(); }
        }
        return false;
    }

    private static boolean saveTarget(List<ScreenActionPolicy.PointTarget> hits, String fallback) {
        if (ScreenActionPolicy.saveControl(fallback)) return true;
        for (ScreenActionPolicy.PointTarget hit : hits)
            if (!hit.editable && ScreenActionPolicy.saveControl(hit.label)) return true;
        return false;
    }

    /** Taps item N of the last description, the item with these words, or a point. */
    String tap(List<String> target) throws Exception {
        safeRoot();
        if (target.size() == 2 && target.get(0).matches("\\d+") && target.get(1).matches("\\d+")) {
            int x = Integer.parseInt(target.get(0)), y = Integer.parseInt(target.get(1));
            Point size = size();
            if (x < 0 || y < 0 || x >= size.x || y >= size.y)
                throw new PhoneBridge.Refused("That point is outside the screen.");
            final int snapshot = screenHash();
            AccessibilityNodeInfo current = safeRoot();
            List<ScreenActionPolicy.PointTarget> hit = new ArrayList<>();
            pointTargets(current, x, y, hit, "root", 0);
            boolean confirmation = (ScreenActionPolicy.pointHasContextual(hit) && confirmationScreenContext(current, 0))
                    || (saveTarget(hit, null) && securityScreenContext(current, 0));
            if (!ScreenSafety.sameSnapshot(snapshot, screenHash()))
                throw new PhoneBridge.Refused("Screen changed; the point was not tapped. Look again with: phone screen");
            ScreenActionPolicy.Decision decision = ScreenActionPolicy.pointDecision(hit, confirmation, null, false, false, false);
            if (decision == ScreenActionPolicy.Decision.REFUSE)
                throw new PhoneBridge.Refused("The point is unlabelled or ambiguous; use a clearly identified control.");
            if (decision == ScreenActionPolicy.Decision.APPROVE) {
                Context words = Lang.of(this);
                String action = words.getString(R.string.screen_action_point, x, y);
                for (int i = hit.size() - 1; i >= 0; i--) {
                    ScreenActionPolicy.PointTarget candidate = hit.get(i);
                    if (!candidate.editable && ScreenActionPolicy.usableLabel(candidate.label)) {
                        action += "\n" + words.getString(R.string.screen_action_tap, shorten(candidate.label, 100));
                        break;
                    }
                }
                ScreenActionApproval.require(this, snapshot, action);
            }
            return tapAt(x, y, "the point", () -> ScreenSafety.sameSnapshot(snapshot, screenHash()));
        }
        StringBuilder joined = new StringBuilder();
        for (String t : target) joined.append(joined.length() == 0 ? "" : " ").append(t);
        String words = joined.toString().trim();
        if (words.isEmpty()) throw new PhoneBridge.Refused("usage: phone tap N | phone tap TEXT | phone tap X Y");
        Rect r;
        String what;
        final String targetLabel;
        final String safetyLabel;
        final boolean contextual, editable, explicitCommit;
        final int targetHash;
        synchronized (this) {
            if (words.matches("\\d+")) {
                int n = Integer.parseInt(words);
                if (items.isEmpty()) describe(200);
                if (!ScreenSafety.sameSnapshot(itemsHash, screenHash())) {
                    clearSnapshot();
                    throw new PhoneBridge.Refused("The screen changed since the last list. Look again with: phone screen");
                }
                if (n < 1 || n > items.size()) {
                    throw new PhoneBridge.Refused("There is no item " + n + ". Look first with: phone screen");
                }
                r = items.get(n - 1);
                targetLabel = labels.get(n - 1);
                safetyLabel = safetyLabels.get(n - 1);
                contextual = contextItems.get(n - 1);
                editable = editableItems.get(n - 1);
                explicitCommit = commitItems.get(n - 1);
                what = "item " + n + (targetLabel.isEmpty() ? "" : " \"" + shorten(targetLabel, 40) + "\"");
            } else {
                describe(400);
                int found = ScreenSafety.uniqueLabel(labels, words);
                if (found == -2) throw new PhoneBridge.Refused("More than one item matches \"" + words
                        + "\". Look with phone screen and choose the correct number.");
                if (found < 0) {
                    throw new PhoneBridge.Refused("Nothing on the screen says \"" + words
                            + "\". Look with: phone screen (it may need: phone swipe up)");
                }
                r = items.get(found);
                targetLabel = labels.get(found);
                safetyLabel = safetyLabels.get(found);
                contextual = contextItems.get(found);
                editable = editableItems.get(found);
                explicitCommit = commitItems.get(found);
                what = "\"" + shorten(targetLabel, 40) + "\"";
            }
            targetHash = itemsHash;
            if (!ScreenSafety.sameSnapshot(targetHash, screenHash())) {
                clearSnapshot();
                throw new PhoneBridge.Refused("The screen changed since the last list. Look again with: phone screen");
            }
            r = new Rect(r);
        }
        AccessibilityNodeInfo current = safeRoot();
        List<ScreenActionPolicy.PointTarget> hit = new ArrayList<>();
        pointTargets(current, r.centerX(), r.centerY(), hit, "root", 0);
        boolean confirmation = ((contextual || ScreenActionPolicy.pointHasContextual(hit))
                && confirmationScreenContext(current, 0))
                || (saveTarget(hit, safetyLabel) && securityScreenContext(current, 0));
        ScreenActionPolicy.Decision decision = ScreenActionPolicy.pointDecision(hit, confirmation, safetyLabel,
                editable, explicitCommit, contextual);
        if (!ScreenSafety.sameSnapshot(targetHash, screenHash()))
            throw new PhoneBridge.Refused("Screen changed; the target was not tapped. Look again with: phone screen");
        if (decision == ScreenActionPolicy.Decision.REFUSE)
            throw new PhoneBridge.Refused("The target is unlabelled or ambiguous; use a clearly identified control.");
        if (decision == ScreenActionPolicy.Decision.APPROVE) {
            String label = safetyLabel == null || safetyLabel.trim().isEmpty() ? "(unlabelled)" : shorten(str(safetyLabel), 100);
            ScreenActionApproval.require(this, targetHash, Lang.of(this).getString(R.string.screen_action_tap, label));
        }
        return tapAt(r.centerX(), r.centerY(), what, new PreviewGuard() {
            @Override public boolean allowed() { return ScreenSafety.sameSnapshot(targetHash, screenHash()); }
        });
    }

    /** A small, local-only list: no XML, screenshot, coordinates or editable text. */
    static final class TapSnapshot {
        final int hash;
        final java.util.List<String> labels;
        final String json;
        TapSnapshot(int hash, java.util.List<String> labels, String json) {
            this.hash = hash; this.labels = labels; this.json = json;
        }
    }

    synchronized TapSnapshot compactTapSnapshot() throws Exception {
        describe(80);
        int hash = itemsHash;
        if (hash == 0 || !ScreenSafety.sameSnapshot(hash, screenHash()))
            throw new PhoneBridge.Refused("Screen changed or is unavailable");
        java.util.List<String> targets = new java.util.ArrayList<>();
        org.json.JSONArray data = new org.json.JSONArray();
        for (int i = 0; i < labels.size() && targets.size() < 20; i++) {
            String label = labels.get(i).trim();
            if (editableItems.get(i) || label.length() > 48 || !OfflinePlannerSafety.safeLabel(label)) continue;
            if (ScreenSafety.uniqueLabel(labels, label) < 0) continue; // no ambiguous duplicate
            targets.add(label);
            data.put(new org.json.JSONObject().put("id", targets.size()).put("label", label));
        }
        if (!ScreenSafety.sameSnapshot(hash, screenHash())) throw new PhoneBridge.Refused("Screen changed");
        return new TapSnapshot(hash, targets, data.toString());
    }

    /** Offline planner taps only an exact, unambiguous label from its unchanged snapshot. */
    String offlinePlannerTap(String task, String label, int snapshot, PreviewGuard session) throws Exception {
        final Rect target;
        synchronized (this) {
            if (!OfflinePlannerSafety.targetAllowed(task, label) || !ScreenSafety.sameSnapshot(snapshot, itemsHash)
                    || !ScreenSafety.sameSnapshot(snapshot, screenHash()) || !session.allowed())
                throw new PhoneBridge.Refused("Unsafe or stale target; stopping.");
            int found = -1;
            for (int i = 0; i < labels.size(); i++) {
                // A search input containing a name is not the matching contact row.
                if (!editableItems.get(i) && labels.get(i).equalsIgnoreCase(label.trim())) {
                    if (found >= 0) throw new PhoneBridge.Refused("Ambiguous target; stopping.");
                    found = i;
                }
            }
            if (found < 0) throw new PhoneBridge.Refused("Target is not on the screen; stopping.");
            target = new Rect(items.get(found));
        }
        return tapAt(target.centerX(), target.centerY(), "offline target", new PreviewGuard() {
            @Override public boolean allowed() {
                return session.allowed() && ScreenSafety.sameSnapshot(snapshot, screenHash());
            }
        });
    }

    private static void editableBoxes(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out, int depth) {
        if (n == null || depth > 50 || !n.isVisibleToUser()) return;
        if (n.isEditable() && n.isEnabled()) out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) editableBoxes(n.getChild(i), out, depth + 1);
    }

    private AccessibilityNodeInfo inputBox() throws Exception {
        AccessibilityNodeInfo root = safeRoot();
        AccessibilityNodeInfo box = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (box != null && box.isEditable() && box.isEnabled() && box.isVisibleToUser()) return box;
        List<AccessibilityNodeInfo> boxes = new ArrayList<>();
        editableBoxes(root, boxes, 0);
        if (boxes.size() == 1) return boxes.get(0);
        if (boxes.isEmpty()) throw new PhoneBridge.Refused("There is no text box on the screen. Tap one first.");
        throw new PhoneBridge.Refused("More than one text box is visible. Tap the intended box first.");
    }

    /** A voice target must still be on the same safe screen immediately before tapping. */
    String voiceTap(String utterance, String requested, PreviewGuard session) throws Exception {
        String result = matchedVoiceTap(utterance, requested, session);
        if (result == null) throw new PhoneBridge.Refused("No unique safe target; repeat the command");
        return result;
    }

    /** False means no unique target was found; never fall back after a tap or error. */
    boolean tryVoiceNavigation(String utterance, PreviewGuard session) throws Exception {
        String requested = com.termant.app.screenvoice.CommandDispatcher.Companion.directNavigationTarget(utterance);
        return requested != null && matchedVoiceTap(utterance, requested, session) != null;
    }

    private String matchedVoiceTap(String utterance, String requested, PreviewGuard session) throws Exception {
        final int snapshot;
        final Rect target;
        synchronized (this) {
            if (!OfflinePlannerSafety.taskAllowed(utterance) || !session.allowed())
                throw new PhoneBridge.Refused("Unsafe voice request");
            describe(200);
            snapshot = itemsHash;
            if (!ScreenSafety.sameSnapshot(snapshot, screenHash()) || !session.allowed())
                throw new PhoneBridge.Refused("Screen changed; repeat the command");
            List<String> candidates = new ArrayList<>();
            for (int i = 0; i < labels.size(); i++) {
                String label = labels.get(i);
                candidates.add(!editableItems.get(i) && OfflinePlannerSafety.safeLabel(label) ? label : "");
            }
            int index = com.termant.app.screenvoice.CommandDispatcher.Companion.fuzzyMatchIndex(requested, candidates);
            if (index == -2) throw new PhoneBridge.Refused("Ambiguous target; repeat the command");
            if (index < 0) return null;
            target = new Rect(items.get(index));
        }
        return tapAt(target.centerX(), target.centerY(), "voice target", new PreviewGuard() {
            @Override public boolean allowed() {
                return session.allowed() && ScreenSafety.sameSnapshot(snapshot, screenHash());
            }
        });
    }

    /** Append final speech only; never clear an existing draft or type into a secret field. */
    synchronized String voiceType(String text, PreviewGuard session) throws Exception {
        AccessibilityNodeInfo root = safeRoot();
        String pkg = String.valueOf(root.getPackageName());
        int snapshot = screenHash();
        AccessibilityNodeInfo box = inputBox();
        if (box.isPassword() || !session.allowed()) throw new PhoneBridge.Refused("Input unavailable");
        Rect bounds = new Rect();
        box.getBoundsInScreen(bounds);
        voicePointerAt(bounds.centerX(), bounds.centerY());
        CharSequence existing = box.getText();
        String before = existing == null ? "" : existing.toString();
        if (before.length() > 5000 || text.length() > 240) throw new PhoneBridge.Refused("Input is too long");
        if (!session.allowed() || !pkg.equals(String.valueOf(safeRoot().getPackageName()))
                || !ScreenSafety.sameSnapshot(snapshot, screenHash()) || !box.refresh())
            throw new PhoneBridge.Refused("Screen changed or cancelled");
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                before.isEmpty() ? text : before + " " + text);
        if (!box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            throw new PhoneBridge.Refused("This box did not take the text");
        return "Typed";
    }

    /** Puts text into the box that has the cursor (or the only box there is). */
    String type(String text) throws Exception {
        safeRoot();
        if (text.isEmpty()) throw new PhoneBridge.Refused("usage: phone type TEXT");
        AccessibilityNodeInfo box = inputBox();
        if (box.isPassword()) {
            throw new PhoneBridge.Refused("This is a password box. Passwords, PINs and OTPs are for the user to type: "
                    + "ask them to do it and tell you when they are done.");
        }
        box.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        if (!box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            throw new PhoneBridge.Refused("This box did not take the text.");
        }
        return "Typed.";
    }

    String voiceScroll(String direction, PreviewGuard guard) throws Exception {
        if (!guard.allowed()) throw new PhoneBridge.Refused("Screen changed or cancelled");
        Point size = size();
        voicePointerAt(size.x / 2, size.y / 2);
        if (!guard.allowed()) throw new PhoneBridge.Refused("Screen changed or cancelled");
        return swipe(direction);
    }

    /** up = the finger moves up, so the page moves on to what is below. */
    String swipe(String direction) throws Exception {
        safeRoot();
        Point s = size();
        float cx = s.x / 2f, cy = s.y / 2f, dx = s.x * 0.32f, dy = s.y * 0.26f;
        Path p = new Path();
        switch (direction) {
            case "up":
                p.moveTo(cx, cy + dy);
                p.lineTo(cx, cy - dy);
                break;
            case "down":
                p.moveTo(cx, cy - dy);
                p.lineTo(cx, cy + dy);
                break;
            case "left":
                p.moveTo(cx + dx, cy);
                p.lineTo(cx - dx, cy);
                break;
            case "right":
                p.moveTo(cx - dx, cy);
                p.lineTo(cx + dx, cy);
                break;
            default:
                throw new PhoneBridge.Refused("usage: phone swipe up|down|left|right  (up shows what is further below)");
        }
        if (!gesture(p, 320)) throw new PhoneBridge.Refused("The swipe did not go through.");
        return "Swiped " + direction + ".";
    }

    String key(String name) throws Exception {
        // Back and home remain usable to leave a protected screen; they read no screen content.
        if (!name.equals("back") && !name.equals("home") && !name.equals("recents")) safeRoot();
        int action;
        switch (name) {
            case "back":
                action = GLOBAL_ACTION_BACK;
                break;
            case "home":
                action = GLOBAL_ACTION_HOME;
                break;
            case "recents":
                action = GLOBAL_ACTION_RECENTS;
                break;
            case "notifications":
                action = GLOBAL_ACTION_NOTIFICATIONS;
                break;
            // Copy and paste act on the text box that has the cursor (Android 13 or newer)
            case "copy":
                if (Build.VERSION.SDK_INT < 33)
                    throw new PhoneBridge.Refused("Copy needs Android 13 or newer. Use the app's own copy instead.");
                action = 16; // AccessibilityService.GLOBAL_ACTION_COPY
                break;
            case "paste":
                if (Build.VERSION.SDK_INT < 33)
                    throw new PhoneBridge.Refused("Paste needs Android 13 or newer. Use the app's own paste instead.");
                action = 17; // AccessibilityService.GLOBAL_ACTION_PASTE
                break;
            case "enter": {
                if (Build.VERSION.SDK_INT < 30) {
                    throw new PhoneBridge.Refused("Enter needs Android 11 or newer. Tap the search or send button instead.");
                }
                final int snapshot = screenHash();
                AccessibilityNodeInfo original = inputBox();
                if (!ScreenSafety.sameSnapshot(snapshot, screenHash()))
                    throw new PhoneBridge.Refused("Screen changed; Enter was not pressed.");
                // Android does not reliably expose what the keyboard's Enter will do.
                // Search is the only positively identified non-submit case; otherwise
                // refuse without a popup and ask for the actual labelled button.
                if (!routineSearchEnter(original))
                    throw new PhoneBridge.Refused("Enter may submit or send. Tap the clearly labelled control instead.");
                AccessibilityNodeInfo box = inputBox();
                if (!original.equals(box) || !ScreenSafety.sameSnapshot(snapshot, screenHash()) || !box.refresh()
                        || !routineSearchEnter(box) || !ScreenSafety.sameSnapshot(snapshot, screenHash()))
                    throw new PhoneBridge.Refused("Search field or screen changed; Enter was not pressed.");
                if (!box.performAction(android.R.id.accessibilityActionImeEnter)) {
                    throw new PhoneBridge.Refused("Enter did nothing here. Tap the search or send button instead.");
                }
                return "Pressed enter.";
            }
            default:
                throw new PhoneBridge.Refused("usage: phone key back|home|recents|notifications|enter|copy|paste");
        }
        if (!performGlobalAction(action)) {
            if (name.equals("copy") || name.equals("paste")) {
                throw new PhoneBridge.Refused("There is no text box with the cursor to " + name
                        + " here. Tap the box first, or use the app's own " + name + ".");
            }
            throw new PhoneBridge.Refused("The phone did not accept '" + name + "'.");
        }
        // Never send a second key just because the screen looks unchanged.
        return "Pressed " + name + ".";
    }

    private static boolean routineSearchEnter(AccessibilityNodeInfo box) {
        String hint = Build.VERSION.SDK_INT >= 26 ? str(box.getHintText()) : "";
        return ScreenActionPolicy.routineSearchEnter(str(box.getViewIdResourceName()), hint,
                str(box.getContentDescription()), box.isFocused(), box.isEnabled(), box.isEditable(),
                box.isVisibleToUser(), box.isPassword());
    }

    /** Wake on an accessibility event, with a short polling fallback for missed events. */
    private void awaitScreenUpdate(long maxMs) throws InterruptedException {
        long generation = screenEvents.generation();
        screenEvents.await(generation, android.os.SystemClock.uptimeMillis() + maxMs);
    }

    /** Preview only: search WhatsApp and open one exact, unique name. Never type or send a message. */
    boolean previewWhatsAppPerson(String name, PreviewGuard guard) throws Exception {
        long end = android.os.SystemClock.elapsedRealtime() + 3500;
        AccessibilityNodeInfo root;
        Rect search = null;
        while (android.os.SystemClock.elapsedRealtime() < end && guard.allowed()) {
            root = safeRoot();
            if (!"com.whatsapp".contentEquals(root.getPackageName())) return false;
            AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (isSearchInput(focused)) break;
            List<Rect> found = new ArrayList<>();
            collectSearchButtons(root, found, 0);
            if (found.size() == 1) { search = found.get(0); break; }
            awaitScreenUpdate(80);
        }
        if (!guard.allowed()) return false;
        if (search != null) tapAt(search.centerX(), search.centerY(), "WhatsApp search", guard);
        AccessibilityNodeInfo box = null;
        while (android.os.SystemClock.elapsedRealtime() < end && guard.allowed()) {
            root = safeRoot();
            if (!"com.whatsapp".contentEquals(root.getPackageName())) return false;
            box = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (isSearchInput(box)) break;
            box = null;
            awaitScreenUpdate(80);
        }
        if (box == null || !guard.allowed()) return false;
        String latin = latinName(name);
        String[] searches = latin.equalsIgnoreCase(name) ? new String[]{name} : new String[]{latin, name};
        String expected = nameKey(name);
        for (String query : searches) {
            if (!guard.allowed() || expected.isEmpty()) return false;
            root = safeRoot();
            if (!"com.whatsapp".contentEquals(root.getPackageName())) return false;
            box = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (!isSearchInput(box)) return false;
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query);
            if (!box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false;
            long until = Math.min(end, android.os.SystemClock.elapsedRealtime() + 1800);
            while (android.os.SystemClock.elapsedRealtime() < until && guard.allowed()) {
                awaitScreenUpdate(80);
                root = safeRoot();
                if (!"com.whatsapp".contentEquals(root.getPackageName())) return false;
                List<Rect> exact = new ArrayList<>();
                collectExactPeople(root, expected, exact, 0);
                if (exact.size() > 1) return false; // ambiguous contacts: the final request handles it
                if (exact.size() == 1) {
                    final Rect r = exact.get(0);
                    // Search results can arrive in batches. Do not tap a transient
                    // singleton, or one whose bounds change during pointer motion.
                    Thread.sleep(250);
                    if (!guard.allowed() || !sameWhatsAppResult(expected, r)) return false;
                    tapAt(r.centerX(), r.centerY(), "matching WhatsApp chat", new PreviewGuard() {
                        @Override public boolean allowed() {
                            return guard.allowed() && sameWhatsAppResult(expected, r);
                        }
                    });
                    return true;
                }
            }
        }
        return false;
    }

    private boolean sameWhatsAppResult(String expected, Rect bounds) {
        try {
            AccessibilityNodeInfo root = safeRoot();
            if (!"com.whatsapp".contentEquals(root.getPackageName())) return false;
            List<Rect> current = new ArrayList<>();
            collectExactPeople(root, expected, current, 0);
            return current.size() == 1 && bounds.equals(current.get(0));
        } catch (Exception e) { return false; }
    }

    private static boolean isSearchInput(AccessibilityNodeInfo n) {
        if (n == null || !n.isVisibleToUser() || !n.isEditable() || n.isPassword()) return false;
        String id = str(n.getViewIdResourceName()).toLowerCase(Locale.ROOT);
        String hint = Build.VERSION.SDK_INT >= 26 ? str(n.getHintText()).toLowerCase(Locale.ROOT) : "";
        String desc = str(n.getContentDescription()).toLowerCase(Locale.ROOT);
        return id.contains("search") || hint.contains("search") || hint.contains("खोज")
                || desc.contains("search") || desc.contains("खोज");
    }

    private static void collectSearchButtons(AccessibilityNodeInfo n, List<Rect> out, int depth) {
        if (n == null || depth > 50 || !n.isVisibleToUser()) return;
        String id = str(n.getViewIdResourceName()).toLowerCase(Locale.ROOT);
        String label = str(n.getContentDescription()).toLowerCase(Locale.ROOT);
        if (n.isEnabled() && !n.isEditable() &&
                (id.endsWith(":id/menuitem_search") || label.equals("search") || label.equals("खोजें") || label.equals("खोज"))) {
            Rect r = new Rect(); n.getBoundsInScreen(r);
            if (!r.isEmpty() && !out.contains(r)) out.add(r);
        }
        for (int i = 0; i < n.getChildCount(); i++) collectSearchButtons(n.getChild(i), out, depth + 1);
    }

    private static void collectExactPeople(AccessibilityNodeInfo n, String wanted, List<Rect> out, int depth) {
        if (n == null || depth > 50 || !n.isVisibleToUser()) return;
        if (!n.isEditable() && n.isEnabled() && wanted.equals(nameKey(str(n.getText())))) {
            AccessibilityNodeInfo click = n;
            for (int i = 0; i < 5 && click != null && !click.isClickable(); i++) click = click.getParent();
            if (click != null && click.isClickable()) {
                Rect r = new Rect(); click.getBoundsInScreen(r);
                if (!r.isEmpty() && !out.contains(r)) out.add(r);
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) collectExactPeople(n.getChild(i), wanted, out, depth + 1);
    }

    private static String latinName(String s) {
        try { return android.icu.text.Transliterator.getInstance("Any-Latin; Latin-ASCII").transliterate(s).trim(); }
        catch (Exception e) { return s; }
    }

    private static String nameKey(String s) {
        return latinName(s).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    // ------------------------------------------------------------ apps

    private static List<ResolveInfo> launchable(Context c) {
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        return c.getPackageManager().queryIntentActivities(main, 0);
    }

    /** The apps that can be opened, one name per line. */
    static String apps(Context c) {
        PackageManager pm = c.getPackageManager();
        List<String> names = new ArrayList<>();
        for (ResolveInfo r : launchable(c)) names.add(str(r.loadLabel(pm)) + "  (" + r.activityInfo.packageName + ")");
        Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
        StringBuilder out = new StringBuilder();
        for (String n : names) out.append(n).append('\n');
        return out.toString();
    }

    boolean foregroundIs(String pkg) {
        AccessibilityNodeInfo root = front();
        return root != null && pkg.contentEquals(root.getPackageName() == null ? "" : root.getPackageName())
                && !blocked(root);
    }

    /** Waits until this app's window is the one in front (a first start takes a few seconds). */
    void waitForApp(String pkg, long ms) throws InterruptedException {
        long until = android.os.SystemClock.uptimeMillis() + Math.max(0, ms);
        while (android.os.SystemClock.uptimeMillis() < until) {
            long generation = screenEvents.generation();
            AccessibilityNodeInfo root = front();
            if (root != null) {
                try {
                    if (pkg.contentEquals(root.getPackageName() == null ? "" : root.getPackageName())
                            && (root.getChildCount() > 0 || root.getText() != null || root.getContentDescription() != null)) return;
                } finally { root.recycle(); }
            }
            long now = android.os.SystemClock.uptimeMillis();
            if (now >= until) return;
            screenEvents.await(generation, Math.min(until, now + 100));
        }
    }

    /** Offline voice refuses ambiguous app names and never opens Termant itself. */
    static String[] openAppExact(Context from, String name) throws Exception {
        PackageManager pm = from.getPackageManager();
        ResolveInfo found = null;
        for (ResolveInfo r : launchable(from)) {
            if (str(r.loadLabel(pm)).equalsIgnoreCase(name) || r.activityInfo.packageName.equals(name)) {
                if (found != null && !found.activityInfo.packageName.equals(r.activityInfo.packageName))
                    throw new PhoneBridge.Refused("Multiple apps have that name.");
                found = r;
            }
        }
        if (found == null || found.activityInfo.packageName.equals(from.getPackageName()))
            throw new PhoneBridge.Refused("No unique external app matches that name.");
        Intent open = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(found.activityInfo.packageName, found.activityInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        from.startActivity(open);
        return new String[]{"Opened " + str(found.loadLabel(pm)) + ".", found.activityInfo.packageName};
    }

    /** Opens the app with this name (or package name). Returns what to say, and the app's package. */
    static String[] openApp(Context from, String name) throws Exception {
        if (name.isEmpty()) throw new PhoneBridge.Refused("usage: phone app NAME   (names: phone apps)");
        PackageManager pm = from.getPackageManager();
        String want = name.toLowerCase(Locale.ROOT);
        ResolveInfo found = null;
        List<ResolveInfo> all = launchable(from);
        for (ResolveInfo r : all) {
            if (str(r.loadLabel(pm)).toLowerCase(Locale.ROOT).equals(want) || r.activityInfo.packageName.equals(name)) {
                found = r;
                break;
            }
        }
        if (found == null) {
            for (ResolveInfo r : all) {
                if (str(r.loadLabel(pm)).toLowerCase(Locale.ROOT).contains(want)) {
                    found = r;
                    break;
                }
            }
        }
        if (found == null) throw new PhoneBridge.Refused("No app called \"" + name + "\" is installed. See: phone apps");
        Intent open = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(found.activityInfo.packageName, found.activityInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        from.startActivity(open);
        return new String[]{"Opened " + str(found.loadLabel(pm)) + ".", found.activityInfo.packageName};
    }
}
