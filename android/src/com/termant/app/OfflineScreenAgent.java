package com.termant.app;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.SpeechRecognizer;
import android.widget.Toast;

import java.util.Arrays;

/** A separate, explicit screen-only session: no chat or network agent is invoked. */
final class OfflineScreenAgent {
    private final TermService service;
    private final Handler main = new Handler(Looper.getMainLooper());
    private NemotronMic mic;
    private volatile boolean on, paused;
    private int generation;
    private Thread action;
    private int utterance;
    private final LiveVoicePreview preview;

    OfflineScreenAgent(TermService service) {
        this.service = service;
        preview = new LiveVoicePreview(new LiveVoicePreview.Host() {
            @Override public boolean mayAct() {
                return on && !paused && !Speak.speaking() && !MainActivity.isOnScreen() && action == null;
            }
            @Override public void previewDone() { }
        });
    }
    boolean isOn() { return on; }
    boolean isPaused() { return paused; }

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
        if (mic != null) { mic.destroy(); mic = null; }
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
        if (mic != null) { mic.destroy(); mic = null; }
        if (value) {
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
                if (claimed && (command == null || command.kind == OfflineScreenCommand.Kind.OPEN_APP)) return;
                if (command != null && command.kind == OfflineScreenCommand.Kind.STOP) { stop(); return; }
                if (command == null) { status(R.string.offline_screen_unknown); return; }
                if (action != null || preview.busy()) { status(R.string.offline_screen_busy); return; }
                // Delay briefly so the transcript is visible; stop cancels this callback.
                main.postDelayed(() -> { if (current()) execute(command, turn); }, 1200);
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

    private void execute(OfflineScreenCommand command, int turn) {
        if (!on || paused || generation != turn || action != null) return;
        action = new Thread(() -> {
            String message;
            try {
                ScreenService screen = ScreenService.get();
                if (!on || paused || generation != turn || screen == null || screen.isScreenBlocked())
                    throw new IllegalStateException("Screen unavailable or protected");
                // Screen voice must never type or tap in Termant's own chat.
                if (command.kind != OfflineScreenCommand.Kind.OPEN_APP &&
                        (MainActivity.isOnScreen() || screen.foregroundIs(service.getPackageName())))
                    throw new IllegalStateException("Open another app before screen commands");
                if (!on || paused || generation != turn || Thread.currentThread().isInterrupted()) return;
                switch (command.kind) {
                    case TAP: message = screen.tap(Arrays.asList(command.argument)); break;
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
                main.post(() -> { if (action == finished) action = null; });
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
