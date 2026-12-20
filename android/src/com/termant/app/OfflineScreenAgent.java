package com.termant.app;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.SpeechRecognizer;
import android.widget.Toast;

import java.util.ArrayDeque;

/** A separate, explicit screen-only session: no chat or network agent is invoked. */
final class OfflineScreenAgent {
    private final TermService service;
    private final Handler main = new Handler(Looper.getMainLooper());
    private NemotronMic mic;
    private volatile boolean on, paused;
    private volatile int generation;
    private Thread action;
    private volatile OfflineScreenPlanner planner;
    private final ArrayDeque<Pending> pending = new ArrayDeque<>();
    private int utterance;
    private static final int MAX_PENDING = 16;
    private static final class Pending {
        final OfflineScreenCommand command;
        final int turn;
        final String task;
        final long ready;
        Pending(OfflineScreenCommand command, String task, int turn) {
            this.command = command;
            this.task = task;
            this.turn = turn;
            this.ready = android.os.SystemClock.elapsedRealtime() + 1200;
        }
    }
    private final LiveVoicePreview preview;

    OfflineScreenAgent(TermService service) {
        this.service = service;
        preview = new LiveVoicePreview(new LiveVoicePreview.Host() {
            @Override public boolean mayAct() {
                return on && !paused && !Speak.speaking() && !MainActivity.isOnScreen()
                        && action == null && pending.isEmpty();
            }
            @Override public void previewDone() { drain(); }
        });
    }
    boolean isOn() { return on; }
    boolean isPaused() { return paused; }
    int queued() { return pending.size(); }

    boolean start() {
        if (on) return true;
        if (!NemotronModel.installed(service) || ScreenService.get() == null ||
                service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false;
        on = true;
        paused = false;
        service.handsFreeStarted();
        Capsule.voice(true, "");
        MainActivity.handsFreeChanged(true, "");
        service.refreshNotification();
        startMic();
        main.post(monitor);
        return true;
    }

    void stop() {
        if (!on) return;
        on = false;
        paused = false;
        ++generation;
        main.removeCallbacksAndMessages(null);
        preview.cancel();
        pending.clear();
        if (mic != null) { mic.destroy(); mic = null; }
        if (planner != null) planner.cancel();
        if (action != null) action.interrupt();
        Capsule.voice(false, "");
        MainActivity.handsFreeChanged(false, "");
        service.handsFreeStopped();
        service.refreshNotification();
    }

    void suspend(boolean value) {
        if (!on || paused == value) return;
        paused = value;
        ++generation;
        main.removeCallbacksAndMessages(null);
        preview.cancel();
        pending.clear();
        if (mic != null) { mic.destroy(); mic = null; }
        if (value) {
            if (planner != null) planner.cancel();
            if (action != null) action.interrupt();
            Capsule.voice(true, "");
        } else startMic();
        if (on) main.post(monitor);
        service.refreshNotification();
    }

    private final Runnable monitor = new Runnable() {
        @Override public void run() {
            if (!on) return;
            if (ScreenService.get() == null || service.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) { stop(); status(R.string.offline_screen_failed); return; }
            // Do not turn Termant's own spoken output into screen actions.
            if (Speak.speaking()) { stop(); return; }
            main.postDelayed(this, 300);
        }
    };

    private void startMic() {
        if (!on || paused) return;
        final int turn = ++generation;
        mic = new NemotronMic(service, true);
        mic.listen(new RecognitionListener() {
            boolean current() { return on && !paused && generation == turn; }
            @Override public void onPartialResults(Bundle b) {
                if (current() && !Speak.speaking()) {
                    String text = Voice.words(b);
                    Capsule.voice(true, text);
                    preview.partial(utterance, text);
                }
            }
            @Override public void onResults(Bundle b) {
                if (!current() || Speak.speaking()) return;
                String words = Voice.words(b);
                int segment = utterance++;
                boolean claimed = preview.claimedApp(segment);
                if (words.isEmpty()) { preview.cancel(); return; }
                preview.finish(segment, words);
                Capsule.voice(true, words);
                OfflineScreenCommand command = OfflineScreenCommand.parse(words);
                // The partial preview already owns WhatsApp navigation for this utterance.
                if (claimed && command != null && command.kind == OfflineScreenCommand.Kind.OPEN_APP) return;
                if (command != null && command.kind == OfflineScreenCommand.Kind.STOP) { stop(); return; }
                if (command == null && !OfflinePlannerSafety.taskAllowed(words)) { status(R.string.offline_screen_unknown); return; }
                if (pending.size() >= MAX_PENDING) { stop(); status(R.string.handsfree_queue_full); return; }
                pending.addLast(new Pending(command, words, turn));
                service.refreshNotification();
                drain();
            }
            @Override public void onError(int error) {
                if (current()) { stop(); status(R.string.offline_screen_failed); }
            }
            @Override public void onReadyForSpeech(Bundle b) { }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float rms) { }
            @Override public void onBufferReceived(byte[] data) { }
            @Override public void onEndOfSpeech() { }
            @Override public void onEvent(int event, Bundle b) { }
        });
    }

    private void drain() {
        if (!on || paused || action != null || pending.isEmpty()) return;
        if (preview.busy()) { main.postDelayed(this::drain, 200); return; }
        Pending next = pending.peekFirst();
        long wait = next.ready - android.os.SystemClock.elapsedRealtime();
        if (wait > 0) { main.postDelayed(this::drain, wait); return; }
        pending.removeFirst();
        service.refreshNotification();
        execute(next.command, next.task, next.turn);
    }

    private void execute(OfflineScreenCommand command, String task, int turn) {
        if (!on || paused || generation != turn || action != null) return;
        action = new Thread(() -> {
            String message;
            try {
                ScreenService screen = ScreenService.get();
                if (!on || paused || generation != turn || screen == null || screen.isScreenBlocked())
                    throw new IllegalStateException("Screen unavailable or protected");
                // Screen voice must never type or tap in Termant's own chat.
                if ((command == null || command.kind != OfflineScreenCommand.Kind.OPEN_APP) &&
                        (MainActivity.isOnScreen() || screen.foregroundIs(service.getPackageName())))
                    throw new IllegalStateException("Open another app before screen commands");
                if (!on || paused || generation != turn || Thread.currentThread().isInterrupted()) return;
                if (command == null) {
                    OfflineScreenPlanner local = new OfflineScreenPlanner(service, new OfflineScreenPlanner.Session() {
                        @Override public boolean active() { return on && !paused && generation == turn && !Speak.speaking(); }
                        @Override public void status(String text) {
                            main.post(() -> { if (on && !paused && generation == turn) Capsule.voice(true, text); });
                        }
                    });
                    planner = local;
                    try { message = local.run(task); } finally { if (planner == local) planner = null; }
                } else switch (command.kind) {
                    case TAP:
                        screen.describe(200);
                        int snapshot = screen.screenHash();
                        message = screen.offlinePlannerTap(task, command.argument, snapshot,
                                () -> on && !paused && generation == turn && !Thread.currentThread().isInterrupted());
                        break;
                    case SCROLL: message = screen.swipe(command.argument); break;
                    case TYPE: message = screen.type(command.argument); break;
                    case BACK: message = screen.key("back"); break;
                    case HOME: message = screen.key("home"); break;
                    case OPEN_APP: message = ScreenService.openAppExact(screen, command.argument)[0]; break;
                    default: return;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                message = e.getMessage() == null ? "Screen action failed" : e.getMessage();
            } finally {
                final Thread finished = Thread.currentThread();
                main.post(() -> {
                    if (action == finished) action = null;
                    drain();
                });
            }
            final String result = message;
            main.post(() -> { if (on && !paused && generation == turn) Capsule.voice(true, result); });
        }, "offline-screen-action");
        action.start();
    }

    private void status(int message) {
        Toast.makeText(service, Lang.of(service).getString(message), Toast.LENGTH_LONG).show();
    }
}
