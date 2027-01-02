package com.termant.app;

import android.Manifest;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.TextView;
import android.widget.Toast;

/** Non-exported entry, reached only after the user taps the assistant strip. */
public final class AssistantEntryActivity extends Activity {
    private static final int MIC = 41;
    private boolean opening;
    private static boolean startingCall;
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        KeyguardManager keyguard = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        if (keyguard == null || keyguard.isKeyguardLocked()) { finish(); return; }
        if (CallActivity.isCallLive()) { CallActivity.returnToCall(this); finish(); return; }
        if (!Ubuntu.isInstalled(this)) {
            Toast.makeText(this, R.string.gvoice_no_ubuntu, Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, MainActivity.class)); finish(); return;
        }
        TextView waiting = new TextView(this);
        waiting.setText(R.string.assistant_connecting); waiting.setGravity(android.view.Gravity.CENTER);
        setContentView(waiting);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC);
        else open();
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != MIC) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) open();
        else { Toast.makeText(this, R.string.gvoice_mic_denied, Toast.LENGTH_LONG).show(); finish(); }
    }
    private void open() {
        if (opening) return;
        if (startingCall) { finish(); return; }
        opening = true;
        startingCall = true;
        Intent service = new Intent(this, TermService.class);
        if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(service); else startService(service);
        Context app = getApplicationContext();
        new Thread(() -> {
            boolean ok = Gvoice.of(app).ensureRunning();
            runOnUiThread(() -> {
                startingCall = false;
                if (isFinishing() || isDestroyed()) return;
                KeyguardManager keyguard = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
                if (keyguard == null || keyguard.isKeyguardLocked()) { finish(); return; }
                if (CallActivity.isCallLive()) { CallActivity.returnToCall(this); finish(); return; }
                if (ok) CallActivity.openDocked(this, Gvoice.of(app).callUrl());
                else Toast.makeText(this, R.string.gvoice_no_server, Toast.LENGTH_LONG).show();
                finish();
            });
        }, "assistant-call-open").start();
    }
}
