package com.termant.app;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * The voice call, as its own activity: the phone is in a call, and the call
 * is a place the phone goes to, not a sheet that lies over the chat. Being
 * the front means the mic and the speakers of every phone are already
 * pointed at it. There is one WebView for the life of the activity — the
 * config changes and the launch mode are set so that nothing recreates it
 * mid-call — and the back key is the activity's own back: the call ends,
 * the app (and the panel that was under it) stays.
 */
public class CallActivity extends Activity {

    static final String EXTRA_URL = "url";

    private WebView web;
    /** Whether the line is live, so leaving the phone mid-call shrinks to a window, not the home screen. */
    private boolean inCall;

    /** Sends this phone to the call screen showing this page. */
    static void open(Context c, String url) {
        Intent i = new Intent(c, CallActivity.class);
        i.putExtra(EXTRA_URL, url);
        // the service's wake is not an activity; from it the system wants the flag
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    @Override
    protected void onCreate(Bundle b) {
        Theme.apply(this);
        setTheme(Theme.isLight() ? R.style.AppTheme_Light : R.style.AppTheme);
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // the call must ring and speak without waiting for a tap
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        web.setBackgroundColor(0xff07090c); // the page's own background; a reload never flashes white
        web.addJavascriptInterface(new Bridge(), "termant");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (url == null) return true;
                String u = url.toLowerCase();
                // the gvoice page stays inside; everything else goes to the browser
                if (u.startsWith("http://127.0.0.1:" + Gvoice.PORT)
                        || u.startsWith("http://localhost:" + Gvoice.PORT)) return false;
                openExternal(url);
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest request) {
                // The page asks for the mic; the app holds RECORD_AUDIO. Grant it
                // here, in place — a system dialog would leave the call screen.
                boolean asksMic = false;
                for (String r : request.getResources()) {
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) asksMic = true;
                }
                boolean hasMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED;
                if (asksMic && hasMic) request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                else request.deny();
            }
        });
        setContentView(web, new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        String url = b != null ? b.getString(EXTRA_URL) : null;
        if (url != null) web.loadUrl(url);
    }

    /** A second ring for a new stamp lands on the screen that is already here. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String url = intent != null ? intent.getStringExtra(EXTRA_URL) : null;
        if (url != null && web != null) web.loadUrl(url);
    }

    /**
     * Mid-call, leaving for another app does not drop the line: the call shrinks
     * into the phone's own small call window (Picture-in-Picture), the page's
     * compact layout takes over, and the line keeps talking underneath.
     */
    @Override
    protected void onUserLeaveHint() {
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

    /** Leaving the small window brings the full call screen back. */
    @Override
    protected void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, android.content.res.Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
    }

    /** The back key is a cut: it says so with a tone, then the line ends. */
    @Override
    public void onBackPressed() {
        cutTone();
        finish();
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
        if (web != null) {
            try {
                web.loadUrl("about:blank");
            } catch (Exception e) {
                // it was already gone
            }
            // the web view is the content; its parent is the window's decor
            ((android.view.ViewGroup) getWindow().getDecorView()).removeView(web);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    /** The page's hand into the activity. Runs on a WebView thread. */
    private final class Bridge {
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
        public void busy(String state) {
            // the page says whether the line is live; that decides the picture-in-picture
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    inCall = "in-call".equals(state);
                }
            });
        }

        /**
         * A big job from the call — make an app, build a site, run a long task —
         * goes to the main chat, where the agent has the terminal and the files.
         */
        @JavascriptInterface
        public void chatSend(final String text) {
            if (text == null || text.trim().isEmpty()) return;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    TermService service = TermService.get();
                    if (service != null && service.chat != null) service.chat.send(text.trim());
                }
            });
        }
    }
}
