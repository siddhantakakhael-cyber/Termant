package com.termant.app;

import android.Manifest;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.os.RemoteException;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;
import java.util.List;

/**
 * Android requires a recognition service with a voice-interaction service.
 * Delegate only explicit recognition requests to another installed provider;
 * this service itself never starts a hotword listener or records in the background.
 */
public final class AssistantRecognitionService extends RecognitionService {
    private SpeechRecognizer delegate;
    private int generation;
    private interface Forward { void send() throws RemoteException; }
    private void send(Forward f) { try { f.send(); } catch (RemoteException ignored) { } }

    @Override protected void onStartListening(Intent intent, Callback caller) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
                || getPackageManager().checkUidPermission(Manifest.permission.RECORD_AUDIO, caller.getCallingUid())
                != PackageManager.PERMISSION_GRANTED) {
            send(() -> caller.error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS));
            return;
        }
        List<ResolveInfo> services = getPackageManager().queryIntentServices(new Intent(RecognitionService.SERVICE_INTERFACE), 0);
        ComponentName chosen = null;
        for (ResolveInfo item : services) {
            if (item.serviceInfo == null || getPackageName().equals(item.serviceInfo.packageName)) continue;
            boolean google = "com.google.android.googlequicksearchbox".equals(item.serviceInfo.packageName);
            boolean system = item.serviceInfo.applicationInfo != null &&
                    (item.serviceInfo.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
            // Never send a caller's audio to an arbitrary newly installed recognizer.
            if (!google && !system) continue;
            ComponentName candidate = new ComponentName(item.serviceInfo.packageName, item.serviceInfo.name);
            if (chosen == null || google) chosen = candidate;
        }
        if (chosen == null) { send(() -> caller.error(SpeechRecognizer.ERROR_CLIENT)); return; }
        release();
        final int id = ++generation;
        try {
            delegate = SpeechRecognizer.createSpeechRecognizer(this, chosen);
            delegate.setRecognitionListener(new RecognitionListener() {
                private boolean current() { return id == generation && delegate != null; }
                @Override public void onReadyForSpeech(Bundle b) { if (current()) send(() -> caller.readyForSpeech(b)); }
                @Override public void onBeginningOfSpeech() { if (current()) send(caller::beginningOfSpeech); }
                @Override public void onRmsChanged(float v) { if (current()) send(() -> caller.rmsChanged(v)); }
                @Override public void onBufferReceived(byte[] b) { if (current()) send(() -> caller.bufferReceived(b)); }
                @Override public void onEndOfSpeech() { if (current()) send(caller::endOfSpeech); }
                @Override public void onError(int error) {
                    if (!current()) return;
                    send(() -> caller.error(error)); release();
                }
                @Override public void onResults(Bundle b) {
                    if (!current()) return;
                    send(() -> caller.results(b)); release();
                }
                @Override public void onPartialResults(Bundle b) { if (current()) send(() -> caller.partialResults(b)); }
                @Override public void onEvent(int type, Bundle b) { }
            });
            delegate.startListening(intent);
        } catch (RuntimeException e) {
            release(); send(() -> caller.error(SpeechRecognizer.ERROR_CLIENT));
        }
    }
    @Override protected void onStopListening(Callback caller) {
        if (delegate != null) { try { delegate.stopListening(); } catch (RuntimeException e) { release(); send(() -> caller.error(SpeechRecognizer.ERROR_CLIENT)); } }
    }
    @Override protected void onCancel(Callback caller) { release(); }
    private void release() {
        generation++;
        if (delegate == null) return;
        try { delegate.cancel(); } catch (RuntimeException ignored) { }
        try { delegate.destroy(); } catch (RuntimeException ignored) { }
        delegate = null;
    }
    @Override public void onDestroy() { release(); super.onDestroy(); }
}
