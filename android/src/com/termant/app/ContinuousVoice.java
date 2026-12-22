package com.termant.app;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.SpeechRecognizer;
import android.widget.Toast;

/** Explicitly enabled Vosk-only hands-free mode, owned by the foreground service. */
final class ContinuousVoice {
    private final TermService service;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandsFreeQueue pending = new HandsFreeQueue();
    private Mic mic;
    private volatile Conversation target;
    private volatile boolean enabled, suspended, recording, loading;
    private int errors, generation, modelGeneration;
    private String heard = "";
    private long readyAfter, retryAfter;
    private final LiveVoicePreview preview;

    ContinuousVoice(TermService service) {
        this.service = service;
        preview = new LiveVoicePreview(new LiveVoicePreview.Host() {
            @Override public boolean mayAct() {
                Conversation c = target;
                if (!enabled || suspended || c == null || c.isBusy() || audioPlaying()
                        || service.chat == null || !service.chat.isLive(c)
                        || service.chat.onScreen() != c || Ask.pending() != null) return false;
                Chat.Message last = c.lastMessage();
                return last == null || last.approve == null || last.approve.isEmpty();
            }
            @Override public void previewDone() {
                if (enabled && pending.size() > 0) main.post(drain);
            }
        });
    }
    boolean isOn() { return enabled; }
    boolean isSuspended() { return suspended || loading || audioPlaying(); }
    private boolean audioPlaying() { return Speak.speaking() || ReplySpeech.active(); }
    int queued() { return pending.size(); }

    boolean start() {
        if (enabled) return true;
        if (!VoskVoice.installed(service) || service.chat == null ||
                service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            return false;
        target = service.chat.onScreen();
        enabled = true;
        suspended = false;
        errors = 0;
        service.handsFreeStarted();
        Capsule.voice(true, "");
        loading = true;
        final int modelTicket = ++modelGeneration;
        update();
        // Model loading can take seconds; do not block the Android UI thread.
        new Thread(() -> {
            Throwable problem = null;
            try { VoskVoice.model(service); } catch (Throwable error) { problem = error; }
            final boolean failed = problem != null;
            main.post(() -> {
                if (!enabled || modelGeneration != modelTicket) return;
                loading = false;
                if (failed) { stop(R.string.handsfree_unavailable); return; }
                update();
                if (!suspended) main.post(listen);
            });
        }, "handsfree-vosk-model").start();
        main.post(monitor);
        return true;
    }

    void stop() { stop(0); }

    void taskStopped(Conversation stopped) {
        if (enabled && stopped == target) stop();
    }

    private void stop(int reason) {
        if (!enabled) return;
        enabled = false;
        suspended = false;
        loading = false;
        ++modelGeneration;
        ++generation;
        preview.cancel();
        main.removeCallbacksAndMessages(null);
        release();
        int dropped = pending.size();
        pending.clear(); // stopping never lets queued commands execute later
        target = null;
        heard = "";
        Capsule.voice(false, "");
        service.handsFreeStopped();
        update();
        if (reason != 0) Toast.makeText(service, reason, Toast.LENGTH_LONG).show();
        else if (dropped > 0) Toast.makeText(service,
                service.getString(R.string.handsfree_dropped, dropped), Toast.LENGTH_LONG).show();
    }

    /** A call or another microphone user gets exclusive access. */
    void suspend(boolean on) {
        if (!enabled || suspended == on) return;
        suspended = on;
        if (on) {
            ++generation;
            preview.cancel();
            release();
            heard = "";
            Capsule.voice(true, "");
        } else {
            errors = 0;
            retryAfter = 0;
            main.postDelayed(listen, 250);
            main.postDelayed(drain, 1200);
        }
        update();
    }

    private void release() {
        recording = false;
        Mic old = mic;
        mic = null;
        if (old != null) old.destroy();
    }

    private final Runnable monitor = new Runnable() {
        @Override public void run() {
            if (!enabled) return;
            if (!VoskVoice.installed(service) ||
                    service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                stop(R.string.handsfree_unavailable);
                return;
            }
            if (service.chat == null || !service.chat.isLive(target) || service.chat.onScreen() != target) {
                stop(R.string.handsfree_chat_changed);
                return;
            }
            // Do not turn the assistant's own spoken answer into a new task.
            if (audioPlaying() && recording) {
                ++generation;
                preview.cancel();
                release();
                heard = "";
                Capsule.voice(true, "");
                update();
            } else if (!audioPlaying() && !suspended && !loading && !recording &&
                    android.os.SystemClock.elapsedRealtime() >= retryAfter) {
                main.removeCallbacks(listen);
                main.postDelayed(listen, 300);
            }
            if (!suspended && pending.size() > 0 && !target.isBusy() &&
                    android.os.SystemClock.elapsedRealtime() >= readyAfter) main.post(drain);
            main.postDelayed(this, 350);
        }
    };

    private final Runnable listen = new Runnable() {
        @Override public void run() {
            if (!enabled || suspended || loading || recording || audioPlaying()) return;
            final int turn = ++generation;
            mic = new VoskMic(service, 60_000);
            recording = true;
            update();
            mic.listen(new RecognitionListener() {
                private boolean current() { return enabled && !suspended && generation == turn; }
                @Override public void onPartialResults(Bundle b) {
                    if (!current() || audioPlaying()) return;
                    String words = Voice.words(b);
                    if (words.isEmpty()) return;
                    heard = words;
                    Capsule.voice(true, words);
                    update();
                    if (pending.size() == 0) preview.partial(turn, words);
                }
                @Override public void onResults(Bundle b) {
                    if (!current()) return;
                    String text = audioPlaying() ? "" : Voice.words(b);
                    HandsFreeUtterance.Kind kind = HandsFreeUtterance.classify(text);
                    if (kind == HandsFreeUtterance.Kind.SEND) preview.finish(turn, text);
                    else preview.cancel();
                    release();
                    errors = 0;
                    if (kind != HandsFreeUtterance.Kind.SEND) {
                        heard = ""; Capsule.voice(true, ""); update();
                    }
                    if (kind == HandsFreeUtterance.Kind.STOP) { stop(); return; }
                    if (kind == HandsFreeUtterance.Kind.REPLY_BIGGER || kind == HandsFreeUtterance.Kind.REPLY_SMALLER) {
                        Overlay.adjustReplyFont(service, kind == HandsFreeUtterance.Kind.REPLY_BIGGER ? 2 : -2);
                    } else if (kind == HandsFreeUtterance.Kind.SHOW_REPLY) {
                        Overlay.showLastAnswer(service);
                    } else if (kind == HandsFreeUtterance.Kind.SEND) {
                        if (!pending.offer(text)) { stop(R.string.handsfree_queue_full); return; }
                        heard = text;
                        Capsule.voice(true, text);
                        update();
                        // Let the user see the recognised words before processing starts.
                        readyAfter = android.os.SystemClock.elapsedRealtime() + 1200;
                        final String displayed = text;
                        main.postDelayed(new Runnable() { @Override public void run() {
                            if (enabled && heard.equals(displayed)) {
                                heard = ""; Capsule.voice(true, ""); update();
                            }
                        }}, 1800);
                        main.removeCallbacks(drain);
                        main.postDelayed(drain, 1200);
                    }
                    main.postDelayed(listen, 200);
                }
                @Override public void onError(int error) {
                    if (!current()) return;
                    preview.cancel();
                    release();
                    if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH) {
                        errors = 0;
                        main.postDelayed(listen, 250);
                    } else if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS || ++errors >= 5) {
                        stop(R.string.handsfree_unavailable);
                    } else {
                        retryAfter = android.os.SystemClock.elapsedRealtime() + 800L * errors;
                        main.postDelayed(listen, 800L * errors);
                    }
                }
                @Override public void onReadyForSpeech(Bundle b) { }
                @Override public void onBeginningOfSpeech() { }
                @Override public void onRmsChanged(float rms) { }
                @Override public void onBufferReceived(byte[] b) { }
                @Override public void onEndOfSpeech() { }
                @Override public void onEvent(int type, Bundle b) { }
            });
        }
    };

    /** Called when the chat changes; post rather than re-enter Conversation.begin(). */
    void chatChanged() {
        if (!enabled) return;
        if (target != null && (target.isBusy() || Ask.pending() != null)) preview.cancel();
        main.removeCallbacks(drain);
        main.postDelayed(drain, 1200);
    }

    private final Runnable drain = new Runnable() {
        @Override public void run() {
            if (!enabled || suspended || loading || audioPlaying() || target == null) return;
            if (preview.busy()) { main.postDelayed(drain, 200); return; }
            long delay = readyAfter - android.os.SystemClock.elapsedRealtime();
            if (delay > 0) { main.postDelayed(drain, delay); return; }
            if (service.chat == null || !service.chat.isLive(target) || service.chat.onScreen() != target) { stop(R.string.handsfree_chat_changed); return; }
            Chat.Message last = target.lastMessage();
            boolean approval = last != null && last.approve != null && !last.approve.isEmpty();
            boolean waiting = approval || Ask.pending() != null;
            String text = pending.take(target.isBusy(), waiting, service.chat.isLive(target));
            if (text == null) return;
            heard = "";
            Capsule.voice(true, "");
            update();
            target.sendHandsFree(text);
        }
    };

    private void update() {
        service.refreshNotification();
        MainActivity.handsFreeChanged(enabled, heard);
    }
}
