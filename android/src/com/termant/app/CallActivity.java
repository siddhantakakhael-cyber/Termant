package com.termant.app;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The voice call, as its own activity: the phone is in a call, and the call
 * is a place the phone goes to, not a sheet that lies over the chat. Being
 * the front means the mic and the speakers of every phone are already
 * pointed at it. There is one WebView for the life of the activity — the
 * config changes and the launch mode are set so that nothing recreates it
 * mid-call — and the back key is the activity's own back: the call ends,
 * the app (and the panel that was under it) stays.
 *
 * The screen the user sees is never a bare WebView: behind the line's page
 * is the app's own night — while the server in Ubuntu wakes, a glowing mark
 * and a word say so; if the line never answers, a word says that too, with
 * the way to try again. A black screen is not an answer the phone gives.
 */
public class CallActivity extends Activity {

    static final String EXTRA_URL = "url";
    private static final String EXTRA_START_DOCKED = "assistant_docked";
    /** The call's own ask to Android for the microphone (a call picked up from a notification). */
    private static final int REQ_MIC = 41;

    private FrameLayout root;
    private WebView web;
    private View waitLayer, errLayer;
    private ValueAnimator pulse;
    private Handler poller;
    private String pendingUrl;
    private boolean pageAlive;
    /** Whether the line is live, so leaving the phone mid-call shrinks to a window, not the home screen. */
    private boolean inCall;
    private boolean returningToChat;
    private boolean startDocked;
    // The running call stays owned by this activity, including when docked.
    private static boolean callScreenVisible, callLive;
    private static long callStartedAt;
    static boolean isCallLive() { return callLive; }
    static long callElapsedMillis() {
        return callLive && callStartedAt > 0 ? android.os.SystemClock.elapsedRealtime() - callStartedAt : 0;
    }
    static void returnToCall(Context c) {
        if (!callLive) return;
        Intent intent = new Intent(c, CallActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(intent);
    }
    static boolean blocksAgentVoice() { return callScreenVisible || callLive; }
    private LiveCallDock callDock;
    private String callPersonaId = "";
    /** Whether this screen paused the wake word's ear for the life of the call. */
    private boolean heldWake;
    /** The page's mic ask, held while Android is asked the same thing. */
    private PermissionRequest pendingMic;

    /** Sends this phone to the call screen showing this page. */
    static void open(Context c, String url) {
        Intent i = new Intent(c, CallActivity.class);
        i.putExtra(EXTRA_URL, url);
        // the service's wake is not an activity; from it the system wants the flag
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    static void openDocked(Context c, String url) {
        Intent i = new Intent(c, CallActivity.class).putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_START_DOCKED, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    @Override
    protected void onCreate(Bundle b) {
        Theme.apply(this);
        setTheme(Theme.isLight() ? R.style.AppTheme_Light : R.style.AppTheme);
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        root = new FrameLayout(this);
        waitLayer = buildWaitLayer();
        errLayer = buildErrLayer();
        web = buildWeb();
        web.setVisibility(View.GONE); // the page arrives on its own schedule

        root.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(waitLayer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(errLayer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        errLayer.setVisibility(View.GONE);
        setContentView(root);

        poller = new Handler(Looper.getMainLooper());
        // The wake word listens through the phone's speech service the whole
        // time the service lives; while the call has the screen, the call's
        // WebView must have the microphone to itself.
        heldWake = false;
        TermService svc = TermService.get();
        if (svc != null) {
            svc.pauseWake();
            heldWake = true;
        }
        // the url rides the intent, not the saved state; a recreation keeps the intent too
        Intent it = getIntent();
        pendingUrl = it != null ? it.getStringExtra(EXTRA_URL) : (b != null ? b.getString(EXTRA_URL) : null);
        startDocked = it != null && it.getBooleanExtra(EXTRA_START_DOCKED, false);
        callPersonaId = Config.persona(this);
        if (pendingUrl != null) startLine();
    }

    /** The line's page: the WebView, with the night behind it. */
    private WebView buildWeb() {
        WebView w = new WebView(this);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // the call must ring and speak without waiting for a tap
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        w.setBackgroundColor(0xff07090c); // the page's own background; a reload never flashes white
        w.addJavascriptInterface(new Bridge(), "termant");
        w.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (url == null) return true;
                // The bridge is available only to the app-packaged call page.
                if (trustedCallPage(url)) return false;
                if (!trustedCallOrigin(url)) openExternal(url);
                return true;
            }
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view, android.webkit.WebResourceRequest request) {
                if (!request.isForMainFrame()) return null;
                String url = request.getUrl() == null ? null : request.getUrl().toString();
                if (trustedCallPage(url)) return packagedCallPage();
                // Never let another page in the bridge-enabled WebView, even through a redirect.
                return new android.webkit.WebResourceResponse("text/plain", "UTF-8",
                        new java.io.ByteArrayInputStream(new byte[0]));
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                // onPageFinished also fires for error/empty documents. Require the
                // packaged script to finish booting before accepting its page.
                if (!pageLoaded(url)) return;
                view.evaluateJavascript("window.termantCallBooted === true", ready -> {
                    if (!"true".equals(ready) || web != view || !url.equals(view.getUrl())) return;
                    pageAlive = true;
                    poller.removeCallbacks(pageWatch);
                    Log.i("Termant", "the call page has opened");
                    stopPulse();
                    waitLayer.setVisibility(View.GONE);
                    errLayer.setVisibility(View.GONE);
                    w.setVisibility(View.VISIBLE);
                });
            }

            @Override
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                // the line's own address failed to load: say so, with the way back
                lineError(failingUrl);
            }

            @Override
            public void onReceivedError(WebView view, android.webkit.WebResourceRequest request,
                    android.webkit.WebResourceError error) {
                // the newer word for the same news, for the newer phones
                if (request.isForMainFrame()) {
                    lineError(request.getUrl() != null ? request.getUrl().toString() : null);
                }
            }
        });
        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest request) {
                // The page asks for the mic. Two layers must say yes: the app
                // holds RECORD_AUDIO, and the WebView gets its own grant here,
                // in place — a system dialog on the call screen would be wrong,
                // but if Android has never been asked (a call picked up from a
                // notification), it is asked now and the page's ask waits.
                if (request.getOrigin() == null || !trustedCallOrigin(request.getOrigin().toString())
                        || web == null || !trustedCallOrigin(web.getUrl())) {
                    Log.w("Termant", "microphone requested by an untrusted call origin");
                    request.deny();
                    return;
                }
                boolean asksMic = false;
                for (String r : request.getResources()) {
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) asksMic = true;
                }
                if (!asksMic) {
                    Log.i("Termant", "the call page asks for something that is not the mic; denied");
                    request.deny();
                    return;
                }
                boolean hasMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED;
                if (hasMic) {
                    Log.i("Termant", "the call page asks for the mic (granted=true)");
                    request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                    return;
                }
                Log.i("Termant", "the call page asks for the mic; Android has not been asked yet");
                if (pendingMic != null) {
                    try {
                        pendingMic.deny(); // only one ask at a time; this one is newer
                    } catch (Exception e) {
                        // it was already answered
                    }
                }
                pendingMic = request;
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            }
        });
        return w;
    }

    /**
     * Android's answer to the call's own mic ask: the page's held ask is
     * answered with it, and the page, which was told to wait, asks again.
     */
    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request != REQ_MIC) {
            super.onRequestPermissionsResult(request, permissions, results);
            return;
        }
        boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        Log.i("Termant", "the call's mic permission: " + (ok ? "granted" : "denied"));
        PermissionRequest held = pendingMic;
        pendingMic = null;
        if (held != null) {
            try {
                if (ok) held.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                else held.deny();
            } catch (Exception e) {
                // the page went away while Android was thinking
            }
        }
        if (ok && web != null) {
            // the page's own ask failed once for want of this permission; it may go again
            web.evaluateJavascript("if (typeof micReady === 'function') micReady();", null);
        }
    }

    private static boolean trustedCallOrigin(String url) {
        if (url == null) return false;
        try {
            android.net.Uri uri = android.net.Uri.parse(url);
            String host = uri.getHost();
            return "http".equalsIgnoreCase(uri.getScheme()) && uri.getUserInfo() == null
                    && ("127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host))
                    && uri.getPort() == Gvoice.PORT;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean trustedCallPage(String url) {
        if (!trustedCallOrigin(url)) return false;
        String path = android.net.Uri.parse(url).getPath();
        return path == null || path.isEmpty() || "/".equals(path);
    }

    /** The server supplies JSON/audio only; never let a local listener replace bridge-enabled HTML. */
    private android.webkit.WebResourceResponse packagedCallPage() {
        try {
            java.io.InputStream stream;
            // Emulator screenshot fixture only: a run-as-created file in a debuggable APK.
            java.io.File fixture = new java.io.File(getFilesDir(), "call-ui-fixture.html");
            if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 && fixture.isFile())
                stream = new java.io.FileInputStream(fixture);
            else stream = getAssets().open("guest/gvoice/index.html");
            return new android.webkit.WebResourceResponse("text/html", "UTF-8", stream);
        } catch (Exception e) {
            Log.e("Termant", "packaged call page unavailable");
            return new android.webkit.WebResourceResponse("text/plain", "UTF-8",
                    new java.io.ByteArrayInputStream(new byte[0]));
        }
    }

    private boolean pageLoaded(String url) {
        return trustedCallPage(url);
    }

    /**
     * A failed load of the line's own address: the screen says it, with the
     * way back. Only the load the screen asked for counts — an old failure
     * from a load a retry has already replaced says nothing.
     */
    private void lineError(String failingUrl) {
        if (pageAlive || web == null || web.getVisibility() != View.VISIBLE) return;
        if (failingUrl == null || !failingUrl.startsWith(Gvoice.BASE)) return;
        if (pendingUrl != null && !failingUrl.startsWith(pendingUrl.split("\\?")[0])) return;
        showNoLine();
    }

    /**
     * The line, from the night: the app keeps asking the server for its
     * answer while the waiting screen says so. The page loads only when the
     * line answers, so what the phone shows is always true.
     */
    private int lineTries;
    private boolean restarted;
    /** How many times the page's load has been asked again: the line answered, but the page did not. */
    private int pageTries;

    /**
     * The page is asked for, and the app keeps an eye on the ask: a phone under
     * load can swallow a page's load without saying a word — no error, no hello.
     * The app asks again, and again, and only then does the screen say so.
     */
    private final Runnable pageWatch = new Runnable() {
        @Override
        public void run() {
            if (pageAlive || web == null || web.getVisibility() != View.VISIBLE) return;
            if (pageTries < 2) {
                pageTries++;
                Log.i("Termant", "the call page has not said hello; the page is asked again (" + pageTries + ")");
                try {
                    web.reload();
                } catch (Exception e) {
                    showNoLine();
                    return;
                }
                poller.postDelayed(this, 10000);
            } else {
                Log.i("Termant", "the call page would not open");
                showNoLine();
            }
        }
    };

    private void startLine() {
        if (pendingUrl == null || web == null) return;
        if (!trustedCallPage(pendingUrl)) {
            Log.w("Termant", "untrusted call address rejected");
            showNoLine();
            return;
        }
        pageAlive = false;
        lineTries = 0;
        restarted = false;
        pageTries = 0;
        poller.removeCallbacks(pageWatch);
        Log.i("Termant", "the call line is asked: " + pendingUrl);
        errLayer.setVisibility(View.GONE);
        web.setVisibility(View.GONE);
        showWait(true);
        askLine();
    }

    /**
     * The ask for the line, from a worker — the ask may wait on the network,
     * and the screen must not wait with it. The answer comes back to the main
     * hand, which alone may touch the screen.
     */
    private void askLine() {
        if (pageAlive || web == null) return;
        final int attempt = ++lineTries;
        new Thread("call-line-ask-" + attempt) {
            @Override
            public void run() {
                final boolean up = Gvoice.of(CallActivity.this).ping();
                poller.post(new Runnable() {
                    @Override
                    public void run() {
                        if (web == null) return; // the screen is gone; the line is not
                        if (pageAlive || attempt != lineTries) return; // a newer ask took over
                        if (up) {
                            Log.i("Termant", "the line has answered; the page is asked");
                            pageTries = 0;
                            poller.removeCallbacks(pageWatch);
                            poller.postDelayed(pageWatch, 10000);
                            stopPulse();
                            waitLayer.setVisibility(View.GONE);
                            web.setVisibility(View.VISIBLE);
                            web.loadUrl(pendingUrl);
                        } else if (lineTries >= 30) { // ~half a minute of waiting
                            Log.i("Termant", "the line has not answered in " + lineTries + " asks");
                            stopPulse();
                            showNoLine();
                        } else {
                            // ten asks unheard: the line may have died under the
                            // phone's load — wake it again, once, and keep asking
                            if (!restarted && lineTries >= 10) {
                                restarted = true;
                                Log.i("Termant", "the line is woken again");
                                new Thread("call-line-restart") {
                                    @Override
                                    public void run() {
                                        Gvoice.of(CallActivity.this).ensureRunning();
                                    }
                                }.start();
                            }
                            poller.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    askLine();
                                }
                            }, 1000);
                        }
                    }
                });
            }
        }.start();
    }

    // ------------------------------------------------- the native night

    private View buildWaitLayer() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);
        v.setBackground(Ui.callNight(this));

        // the mark: a glow, and inside it, the phone
        LinearLayout mark = new LinearLayout(this);
        mark.setGravity(Gravity.CENTER);
        mark.setId(R.id.call_mark);
        int side = dp(92);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setStroke(dp(2), Theme.accent());
        ring.setColor(Theme.accentSoft());
        mark.setBackground(ring);
        ImageView ic = new ImageView(this);
        ic.setImageDrawable(Ui.icon(this, R.drawable.ic_phone, Theme.accent()));
        int ip = dp(14);
        ic.setPadding(ip, ip, ip, ip);
        int icSide = dp(28);
        mark.addView(ic, new LinearLayout.LayoutParams(side - ip * 2, side - ip * 2));
        LinearLayout.LayoutParams markSize = new LinearLayout.LayoutParams(side, side);
        markSize.bottomMargin = dp(22);
        v.addView(mark, markSize);

        TextView name = new TextView(this);
        name.setText(R.string.app_name);
        name.setTextSize(Ui.DISPLAY);
        name.setTypeface(Ui.medium());
        name.setTextColor(Theme.text());
        v.addView(name);

        TextView waiting = new TextView(this);
        waiting.setText(R.string.call_waiting);
        waiting.setTextSize(Ui.BODY);
        waiting.setTextColor(Theme.muted());
        int pad = dp(8);
        waiting.setPadding(pad, dp(4), pad, 0);
        v.addView(waiting);

        TextView note = new TextView(this);
        note.setText(R.string.call_waiting_note);
        note.setTextSize(Ui.CAPTION);
        note.setTextColor(Theme.muted());
        note.setLineSpacing(dp(2), 1f);
        note.setPadding(dp(28), 0, dp(28), 0);
        v.addView(note);

        startPulse(mark);
        return v;
    }

    private View buildErrLayer() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);
        v.setBackground(Ui.callNight(this));

        LinearLayout mark = new LinearLayout(this);
        mark.setGravity(Gravity.CENTER);
        int side = dp(84);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setStroke(dp(2), Theme.error());
        mark.setBackground(ring);
        ImageView ic = new ImageView(this);
        ic.setImageDrawable(Ui.icon(this, R.drawable.ic_phone, Theme.error()));
        int ip = dp(13);
        ic.setPadding(ip, ip, ip, ip);
        mark.addView(ic, new LinearLayout.LayoutParams(side - ip * 2, side - ip * 2));
        LinearLayout.LayoutParams markSize = new LinearLayout.LayoutParams(side, side);
        markSize.bottomMargin = dp(20);
        v.addView(mark, markSize);

        TextView title = new TextView(this);
        title.setText(R.string.call_noline);
        title.setTextSize(Ui.TITLE);
        title.setTypeface(Ui.medium());
        title.setTextColor(Theme.text());
        v.addView(title);

        TextView note = new TextView(this);
        note.setText(R.string.call_noline_note);
        note.setTextSize(Ui.CAPTION);
        note.setTextColor(Theme.muted());
        note.setLineSpacing(dp(2), 1f);
        note.setGravity(Gravity.CENTER);
        note.setPadding(dp(28), dp(6), dp(28), 0);
        v.addView(note);

        TextView retry = Ui.primaryButton(this, getString(R.string.call_retry));
        int h = dp(42);
        retry.setMinHeight(h);
        retry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View w) {
                startLine();
            }
        });
        LinearLayout.LayoutParams retrySize = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, h);
        retrySize.topMargin = dp(18);
        v.addView(retry, retrySize);
        return v;
    }

    private void showWait(boolean on) {
        if (waitLayer == null) return;
        waitLayer.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) startPulse(findMark());
        else stopPulse();
    }

    private void showNoLine() {
        if (waitLayer != null) waitLayer.setVisibility(View.GONE);
        stopPulse();
        if (errLayer != null) errLayer.setVisibility(View.VISIBLE);
        if (web != null) web.setVisibility(View.GONE);
    }

    private View findMark() {
        return waitLayer != null ? waitLayer.findViewById(R.id.call_mark) : null;
    }

    /** The mark breathes while the line is being reached. */
    private void startPulse(View mark) {
        if (mark == null) return;
        stopPulse();
        try {
            pulse = ValueAnimator.ofFloat(1f, 1.18f, 1f);
            pulse.setDuration(1800);
            pulse.setRepeatCount(ValueAnimator.INFINITE);
            pulse.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator animation) {
                    float f = (Float) animation.getAnimatedValue();
                    mark.setScaleX(f);
                    mark.setScaleY(f);
                    mark.setAlpha(0.75f + 0.25f * Math.min(1f, f - 0.5f));
                }
            });
            pulse.start();
        } catch (Exception e) {
            pulse = null; // this phone will not breathe; the mark still says hello
        }
    }

    private void stopPulse() {
        if (pulse != null) {
            try {
                pulse.cancel();
            } catch (Exception e) {
                // it was already still
            }
            pulse = null;
        }
        View mark = findMark();
        if (mark != null) {
            mark.setScaleX(1f);
            mark.setScaleY(1f);
            mark.setAlpha(1f);
        }
    }

    /** A second ring for a new stamp lands on the screen that is already here. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String url = intent != null ? intent.getStringExtra(EXTRA_URL) : null;
        if (url != null) {
            pendingUrl = url;
            startLine();
        }
    }

    /**
     * Keep the existing call alive when leaving. Show a bottom dock when an
     * overlay is allowed; Android picture-in-picture remains a fallback.
     */
    @Override
    protected void onUserLeaveHint() {
        if (returningToChat) { super.onUserLeaveHint(); return; }
        if (inCall) {
            showCallDock();
            if (callDock != null) { super.onUserLeaveHint(); return; }
        }
        if (inCall && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            try {
                android.app.PictureInPictureParams params =
                        new android.app.PictureInPictureParams.Builder()
                                .setAspectRatio(new android.util.Rational(3, 4))
                                .build();
                enterPictureInPictureMode(params);
                return;
            } catch (Exception e) {
                // this phone will not go picture-in-picture; the line stays as it is
            }
        }
        super.onUserLeaveHint();
    }

    private void showCallDock() {
        hideCallDock();
        callDock = LiveCallDock.show(this, new LiveCallDock.Actions() {
            @Override public void open() {
                startActivity(new Intent(CallActivity.this, CallActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            }
            @Override public void mute() {
                if (web != null) web.evaluateJavascript("document.getElementById('mute').click()", null);
            }
            @Override public void end() {
                if (web != null) web.evaluateJavascript("document.getElementById('end').click()", null);
                hideCallDock();
            }
            @Override public void persona(String id) {
                if (web == null || Ask.pending() != null) return;
                web.evaluateJavascript("typeof switchCallPersona === 'function' && switchCallPersona("
                        + org.json.JSONObject.quote(id) + ")", result -> {
                    if (!"true".equals(result)) android.widget.Toast.makeText(CallActivity.this,
                            R.string.call_persona_busy, android.widget.Toast.LENGTH_LONG).show();
                });
            }
        });
        if (callDock != null) callDock.setPersona(callPersonaId);
    }

    private void hideCallDock() {
        if (callDock != null) { callDock.hide(); callDock = null; }
    }

    @Override protected void onResume() {
        super.onResume();
        callScreenVisible = true;
        returningToChat = false;
        hideCallDock();
    }

    @Override protected void onPause() {
        super.onPause();
        callScreenVisible = false;
    }

    /** Leaving the small window brings the full call screen back. */
    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, android.content.res.Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
    }

    /** A live call stays owned by this activity while chat is brought to the front. */
    @Override
    public void onBackPressed() {
        if (inCall) {
            returningToChat = true;
            showCallDock();
            Intent chat = new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(chat);
            return;
        }
        if (pageAlive && web != null) {
            web.evaluateJavascript("if (typeof endCall === 'function') endCall();", null);
            poller.postDelayed(new Runnable() {
                @Override public void run() { if (!isFinishing()) finish(); }
            }, 2000);
        } else {
            finish();
        }
    }

    /** The app-side cut tone, for ends that do not go through the page. */
    private void cutTone() {
        new Thread("call-cut-tone") {
            @Override
            public void run() {
                android.media.ToneGenerator tg = null;
                try {
                    tg = new android.media.ToneGenerator(
                            android.media.AudioManager.STREAM_VOICE_CALL, 80);
                    tg.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 260);
                    Thread.sleep(300);
                } catch (Exception e) {
                    // no tone available; the cut is still a cut
                } finally {
                    if (tg != null) {
                        try {
                            tg.release();
                        } catch (Exception e) {
                            // it was already gone
                        }
                    }
                }
            }
        }.start();
    }

    /** Opens a link the call page met, in the phone's own browser. */
    private void openExternal(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            // no browser on this phone; the link is not the call
        } catch (Exception e) {
            // same
        }
    }

    @Override
    protected void onDestroy() {
        callScreenVisible = false;
        callLive = false;
        callStartedAt = 0;
        hideCallDock();
        if (poller != null) poller.removeCallbacksAndMessages(null);
        stopPulse();
        // the call had the microphone to itself; the wake word may hear again
        if (heldWake) {
            heldWake = false;
            TermService svc = TermService.get();
            if (svc != null) svc.resumeWake();
        }
        // the screen was shared for this call only; the loop stops with it
        ScreenService.liveStop();
        if (web != null) {
            try {
                web.loadUrl("about:blank");
            } catch (Exception e) {
                // it was already gone
            }
            if (root != null) root.removeView(web);
            else if (web.getParent() instanceof android.view.ViewGroup)
                ((android.view.ViewGroup) web.getParent()).removeView(web);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    private int dp(float value) {
        return (int) (getResources().getDisplayMetrics().density * value);
    }

    /** The page's hand into the activity. Runs on a WebView thread. */
    private final class Bridge {
        /** Read only on an explicit call, never expose the settings key via the local HTTP API. */
        @JavascriptInterface
        public String googleCallKey() {
            String value = Config.keys(CallActivity.this).get("GOOGLE_GENERATIVE_AI_API_KEY");
            return value == null ? "" : value;
        }

        @JavascriptInterface
        public String customCallPersonas() {
            org.json.JSONArray list = new org.json.JSONArray();
            for (CustomAgents.Agent agent : CustomAgents.list(CallActivity.this)) {
                try { list.put(new org.json.JSONObject().put("id", agent.id).put("name", agent.name)
                        .put("style", Config.personaStyle(CallActivity.this, agent.id))); }
                catch (org.json.JSONException ignored) { }
            }
            return list.toString();
        }

        @JavascriptInterface
        public void close() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    finish();
                }
            });
        }

        @JavascriptInterface
        public void minimize() {
            runOnUiThread(new Runnable() {
                @Override public void run() { onBackPressed(); }
            });
        }

        @JavascriptInterface
        public void busy(String state) {
            // the page says whether the line is live; that decides the picture-in-picture
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    boolean next = "in-call".equals(state);
                    if (next && !inCall) callStartedAt = android.os.SystemClock.elapsedRealtime();
                    if (!next) callStartedAt = 0;
                    inCall = next;
                    callLive = inCall;
                    if (inCall && startDocked) {
                        startDocked = false;
                        showCallDock();
                        if (callDock != null) moveTaskToBack(true);
                    }
                    if (!inCall) hideCallDock();
                }
            });
        }

        /** Persona changes wait until the current screen approval has resolved. */
        @JavascriptInterface
        public boolean personaAllowed() { return Ask.pending() == null; }

        @JavascriptInterface
        public void personaChanged(String id) {
            if (id == null || !(id.isEmpty() || "ultron".equals(id) || "jarvis".equals(id)
                    || "miss_minute".equals(id) || "friday".equals(id)
                    || !CustomAgents.name(CallActivity.this, id).isEmpty())) return;
            runOnUiThread(() -> {
                callPersonaId = id;
                if (callDock != null) callDock.setPersona(id);
            });
        }

        /** Only the current partial transcription is displayed; it is not logged or persisted. */
        @JavascriptInterface
        public void caption(String who, String text) {
            if (!("me".equals(who) || "her".equals(who)) || text == null) return;
            final String speaker = who;
            final String visible = text.length() > 500 ? text.substring(text.length() - 500) : text;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (inCall && callDock != null) callDock.caption(speaker, visible);
                }
            });
        }

        /**
         * A big job from the call — make an app, build a site, run a long task —
         * goes to the main chat, where the agent has the terminal and the files.
         */
        @JavascriptInterface
        public boolean chatSend(final String text) {
            if (text == null || text.trim().isEmpty()) return false;
            return onMain(() -> {
                TermService service = TermService.get();
                if (service == null || service.chat == null || service.chat.isBusy()) return false;
                service.chat.send(text.trim());
                return true;
            }, false);
        }

        /** Read and write chat state on its owner thread, not the WebView thread. */
        private <T> T onMain(java.util.concurrent.Callable<T> action, T fallback) {
            java.util.concurrent.FutureTask<T> task = new java.util.concurrent.FutureTask<>(action);
            runOnUiThread(task);
            try { return task.get(2, java.util.concurrent.TimeUnit.SECONDS); }
            catch (Exception e) { task.cancel(false); return fallback; }
        }

        /** Chat identity and reply position prevent attributing an older reply to a new task. */
        @JavascriptInterface
        public String chatResult() {
            return onMain(() -> {
                TermService service = TermService.get();
                if (service == null || service.chat == null) return "{}";
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("busy", service.chat.isBusy());
                o.put("id", service.chat.id());
                o.put("index", service.chat.lastAgentIndex());
                o.put("text", service.chat.lastAgentText());
                return o.toString();
            }, "{}");
        }

        /** The screen's newest frame for the call's live view, as JSON. */
        @JavascriptInterface
        public String screen() {
            return ScreenService.liveFrame();
        }

        /** Starts the live view of the screen (one frame a second). JSON answer. */
        @JavascriptInterface
        public String screenOn() {
            return ScreenService.liveStart();
        }

        /** The call no longer needs the screen. */
        @JavascriptInterface
        public void screenOff() {
            ScreenService.liveStop();
        }
    }
}
