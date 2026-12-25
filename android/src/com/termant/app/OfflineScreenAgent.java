package com.termant.app;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.widget.Toast;

import com.termant.app.screenvoice.CommandDispatcher;
import org.json.JSONObject;
import org.vosk.Recognizer;
import org.vosk.android.SpeechService;
import java.util.ArrayDeque;

/** Screen-only, opt-in voice session. No speech, chat or online model is invoked here. */
final class OfflineScreenAgent {
    private final TermService service;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CommandDispatcher gate = new CommandDispatcher(250, 800);
    private final ScreenVoiceOverlay overlay;
    private final SmallTapPlanner planner = new SmallTapPlanner();
    private final ArrayDeque<Pending> queue = new ArrayDeque<>();
    private volatile boolean on, paused;
    private volatile int generation;
    private long utterance;
    private SpeechService speech;
    private Recognizer recognizer;
    private ScreenVoiceLoop hindiSpeech;
    private boolean hindi;
    private Thread action;
    private String preview = "";

    private static final class Pending {
        final CommandDispatcher.Action action;
        final String words;
        final int generation;
        final HindiScreenVoice.Marker marker;
        Pending(CommandDispatcher.Action action, String words, int generation, HindiScreenVoice.Marker marker) {
            this.action = action; this.words = words; this.generation = generation; this.marker = marker;
        }
    }

    OfflineScreenAgent(TermService service) {
        this.service = service;
        overlay = new ScreenVoiceOverlay(service, this::stop);
    }
    boolean isOn() { return on; }
    boolean isPaused() { return paused; }
    int queued() { return queue.size(); }

    boolean start(boolean useHindi) {
        if (on) return true;
        if (!(useHindi ? IndicModelManager.present(service) : VoskVoice.installed(service)) || ScreenService.get() == null ||
                !ScreenVoiceOverlay.permitted(service) ||
                service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            return false;
        hindi = useHindi;
        on = true;
        paused = MainActivity.isOnScreen();
        gate.start();
        service.handsFreeStarted();
        service.refreshNotification();
        if (!paused) startMic();
        main.post(monitor);
        update(false);
        return true;
    }

    void stop() {
        if (!on) return;
        on = false; paused = false; ++generation;
        gate.cancel(); queue.clear();
        main.removeCallbacksAndMessages(null);
        release();
        planner.cancel();
        if (action != null) action.interrupt();
        SmallScreenModel.stop();
        ScreenService screen = ScreenService.get();
        if (screen != null) screen.voicePointer(false);
        overlay.close();
        service.handsFreeStopped();
        service.refreshNotification();
    }

    void suspend(boolean value) {
        if (!on || paused == value) return;
        paused = value; ++generation; queue.clear();
        gate.cancel(); release(); preview = "";
        planner.cancel();
        if (action != null) action.interrupt();
        ScreenService screen = ScreenService.get();
        if (screen != null) screen.voicePointer(!value && !MainActivity.isOnScreen());
        if (!value) { gate.start(); startMic(); }
        update(false);
        service.refreshNotification();
    }

    private final Runnable monitor = new Runnable() {
        @Override public void run() {
            if (!on) return;
            if (ScreenService.get() == null || !ScreenVoiceOverlay.permitted(service) ||
                    service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                stop(); status(R.string.offline_screen_failed); return;
            }
            // Never interpret Termant's own spoken output as a screen command.
            if (Speak.speaking() && !paused) { stop(); return; }
            main.postDelayed(this, 400);
        }
    };

    private void startMic() {
        if (!on || paused) return;
        final int ticket = ++generation;
        // Warm the optional local model in parallel so the first final command
        // need not pay the whole cold-start cost. Stop/cancellation invalidates it.
        if (SmallScreenModel.ready(service)) {
            new Thread(() -> SmallScreenModel.ensure(service, () -> current(ticket)
                    && !MainActivity.isOnScreen() && !Thread.currentThread().isInterrupted()),
                    "screen-small-warmup").start();
        }
        if (hindi) {
            hindiSpeech = new ScreenVoiceLoop(new HindiScreenVoice(service), r -> main.post(r),
                    new ScreenVoiceLoop.Listener() {
                        @Override public void onText(String text, Object marker) {
                            if (!current(ticket)) return;
                            CommandDispatcher.Action proposed = gate.onFinal(utterance++, text, SystemClock.elapsedRealtime());
                            if (!(proposed instanceof CommandDispatcher.Action.Stop) && !(marker instanceof HindiScreenVoice.Marker)) return;
                            accept(proposed, text, ticket, (HindiScreenVoice.Marker) marker);
                        }
                        @Override public void onError(String type) {
                            if (!current(ticket)) return;
                            android.util.Log.w("Termant", "Hindi screen voice stopped: " + type);
                            stop(); status(R.string.offline_screen_failed);
                        }
                    });
            hindiSpeech.start();
            ScreenService screen = ScreenService.get();
            if (screen != null) screen.voicePointer(true);
            update(false);
            return;
        }
        // Loading a model can take seconds; never block the main thread.
        new Thread(() -> {
            try {
                final org.vosk.Model model = VoskVoice.model(service);
                main.post(() -> {
                    if (!current(ticket)) return;
                    try {
                        recognizer = new Recognizer(model, 16000f);
                        recognizer.setEndpointerDelays(5f, 0.4f, 25f);
                        speech = new SpeechService(recognizer, 16000f);
                        if (!speech.startListening(listener(ticket))) throw new IllegalStateException("mic busy");
                        ScreenService screen = ScreenService.get();
                        if (screen != null) screen.voicePointer(true);
                        update(false);
                    } catch (Throwable error) { stop(); status(R.string.offline_screen_failed); }
                });
            } catch (Throwable error) {
                main.post(() -> { if (current(ticket)) { stop(); status(R.string.offline_screen_failed); } });
            }
        }, "screen-voice-model").start();
    }

    private boolean current(int ticket) { return on && !paused && generation == ticket; }
    private org.vosk.android.RecognitionListener listener(final int ticket) {
        return new org.vosk.android.RecognitionListener() {
            @Override public void onPartialResult(String json) {
                if (!current(ticket)) return;
                String text = result(json, "partial");
                preview = text; update(false);
                accept(gate.onPartial(utterance, text, SystemClock.elapsedRealtime()), text, ticket);
            }
            @Override public void onResult(String json) {
                if (!current(ticket)) return;
                String text = result(json, "text");
                preview = text; update(false);
                accept(gate.onFinal(utterance++, text, SystemClock.elapsedRealtime()), text, ticket);
            }
            @Override public void onFinalResult(String json) { }
            @Override public void onError(Exception error) {
                if (current(ticket)) { stop(); status(R.string.offline_screen_failed); }
            }
            @Override public void onTimeout() {
                if (current(ticket)) { stop(); status(R.string.offline_screen_failed); }
            }
        };
    }

    private static String result(String json, String key) {
        try { return new JSONObject(json).optString(key, "").trim(); }
        catch (Exception ignored) { return ""; }
    }

    private void accept(CommandDispatcher.Action proposed, String text, int ticket) {
        accept(proposed, text, ticket, null);
    }

    private void accept(CommandDispatcher.Action proposed, String text, int ticket, HindiScreenVoice.Marker marker) {
        if (proposed == null || !current(ticket)) return;
        if (proposed instanceof CommandDispatcher.Action.Stop) { stop(); return; }
        // Never replay a command on a later, different screen after an earlier action.
        if (action != null || !queue.isEmpty()) {
            preview = service.getString(R.string.offline_screen_busy);
            update(false);
            return;
        }
        queue.addLast(new Pending(proposed, text, ticket, marker));
        service.refreshNotification();
        drain();
    }

    private void drain() {
        if (!on || paused || action != null || queue.isEmpty()) return;
        Pending next = queue.removeFirst();
        action = new Thread(() -> {
            boolean ok = false;
            try {
                ScreenService screen = ScreenService.get();
                ScreenService.PreviewGuard guard = () -> current(next.generation)
                        && !Thread.currentThread().isInterrupted() && !MainActivity.isOnScreen()
                        && ScreenService.get() == screen && !screen.isScreenBlocked()
                        && (next.marker == null || next.marker.matches(screen));
                if (screen == null || !guard.allowed() || screen.foregroundIs(service.getPackageName())) return;
                CommandDispatcher.Action what = next.action;
                if (what instanceof CommandDispatcher.Action.Tap) {
                    screen.voiceTap(next.words, ((CommandDispatcher.Action.Tap) what).getLabel(), guard);
                } else if (what instanceof CommandDispatcher.Action.Type) {
                    screen.voiceType(((CommandDispatcher.Action.Type) what).getText(), guard);
                } else if (what instanceof CommandDispatcher.Action.Scroll) {
                    if (!guard.allowed()) return;
                    String direction = ((CommandDispatcher.Action.Scroll) what).getDirection();
                    // Scroll down means move the finger up.
                    screen.voiceScroll("down".equals(direction) ? "up" : "down", guard);
                } else if (what instanceof CommandDispatcher.Action.Plan) {
                    String task = ((CommandDispatcher.Action.Plan) what).getTask();
                    // A unique visible label needs no model. Only a clean miss may
                    // reach the planner; cancellation or action errors never replay.
                    ok = screen.tryVoiceNavigation(task, guard) || planner.run(service, task, screen, guard);
                    return;
                } else if (what instanceof CommandDispatcher.Action.SystemKey) {
                    if (!guard.allowed()) return;
                    screen.key(((CommandDispatcher.Action.SystemKey) what).getName());
                } else return;
                ok = true;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                android.util.Log.i("Termant", "screen voice action cancelled");
            } catch (Exception e) {
                // Do not log spoken words or screen labels. Fail closed and show
                // the not-done status instead of silently losing the command.
                android.util.Log.w("Termant", "screen voice action refused: " + e.getClass().getSimpleName());
            } finally {
                final boolean executed = ok;
                final Thread finished = Thread.currentThread();
                main.post(() -> {
                    if (action == finished) action = null;
                    if (current(next.generation)) {
                        preview = executed ? service.getString(R.string.screen_voice_executed)
                                : service.getString(R.string.screen_voice_not_executed);
                        update(executed);
                        if (executed) vibrate();
                    }
                    drain();
                });
            }
        }, "screen-voice-action");
        action.start();
    }

    private void vibrate() {
        try {
            Vibrator v = (Vibrator) service.getSystemService(android.content.Context.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) {
                if (android.os.Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(20, VibrationEffect.DEFAULT_AMPLITUDE));
                else v.vibrate(20);
            }
        } catch (Exception ignored) { }
    }
    private void release() {
        ScreenVoiceLoop hindiLoop = hindiSpeech; hindiSpeech = null;
        if (hindiLoop != null) hindiLoop.stop();
        SpeechService old = speech; speech = null;
        Recognizer r = recognizer; recognizer = null;
        if (old != null) { try { old.cancel(); } catch (Exception ignored) { }
            try { old.shutdown(); } catch (Exception ignored) { } }
        if (r != null) try { r.close(); } catch (Exception ignored) { }
    }
    private void update(boolean executed) { overlay.update(on, paused, preview, executed); }
    private void status(int message) { Toast.makeText(service, message, Toast.LENGTH_LONG).show(); }
}
