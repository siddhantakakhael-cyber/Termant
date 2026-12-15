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
            // the page says whether the line is live; the screen decides nothing from it
        }
    }
}
