package com.termant.app;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/** Best-effort WhatsApp navigation from stable speech partials; never sends a message. */
final class LiveVoicePreview {
    interface Host {
        /** A live, opted-in voice session with an idle target and no question awaiting an answer. */
        boolean mayAct();
        void previewDone();
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Host host;
    private IncrementalSession session;
    private Thread worker;
    private int turn = -1;
    private String lastPartial = "";
    private boolean settling;

    LiveVoicePreview(Host host) { this.host = host; }

    void partial(int utterance, String words) {
        if (!mayAct() || ScreenService.get() == null) return;
        if (turn != utterance) {
            if (worker != null) return;
            reset();
            turn = utterance;
            session = new IncrementalSession();
        }
        if (session == null || session.isFinished()) return;
        session.partial(words);
        if (session.isCancelled()) { cancel(); return; }
        if (words.equals(lastPartial)) return; // repeated speech partials must not postpone stability forever
        lastPartial = words;
        main.removeCallbacks(evaluate);
        settling = true;
        main.postDelayed(evaluate, 450);
    }

    void finish(int utterance, String finalText) {
        if (utterance != turn || session == null) return;
        session.finish(finalText);
        main.removeCallbacks(evaluate);
        settling = false;
        if (session.isCancelled()) { cancel(); return; }
        // If an app launch is still underway, its completion may use the stable
        // partial recipient only if the final transcript agrees with it.
        if (worker == null) evaluate.run();
    }

    boolean busy() { return worker != null || settling; }
    boolean claimedApp(int utterance) {
        return utterance == turn && session != null && session.appClaimed();
    }

    // Chat and approval state belong to the UI thread. Never read them directly
    // from a preview worker; a stalled UI fails closed rather than acting later.
    private boolean mayAct() {
        if (Looper.myLooper() == Looper.getMainLooper()) return host.mayAct();
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        final boolean[] allowed = {false};
        main.post(new Runnable() { @Override public void run() {
            try { allowed[0] = host.mayAct(); } finally { done.countDown(); }
        }});
        try { return done.await(750, java.util.concurrent.TimeUnit.MILLISECONDS) && allowed[0]; }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
    }

    void cancel() {
        if (session != null) session.cancel();
        main.removeCallbacks(evaluate);
        settling = false;
        if (worker != null) worker.interrupt();
    }

    private void reset() {
        cancel();
        session = null;
        lastPartial = "";
        turn = -1;
    }

    private final Runnable evaluate = new Runnable() {
        @Override public void run() {
            settling = false;
            if (session == null || session.isCancelled() || worker != null || !mayAct()) {
                if (worker == null) host.previewDone();
                return;
            }
            final IncrementalSession current = session;
            final ScreenService screen = ScreenService.get();
            if (screen == null) { current.cancel(); host.previewDone(); return; }
            if (current.claimApp()) {
                worker = new Thread(new Runnable() { @Override public void run() {
                    boolean ok = false;
                    try {
                        if (current.allowApp() && mayAct() && !screen.isScreenBlocked()) {
                            ScreenService.openApp(screen, "com.whatsapp");
                            screen.waitForApp("com.whatsapp", 5000);
                            ok = current.allowApp() && mayAct() && screen.foregroundIs("com.whatsapp");
                        }
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    } catch (Exception e) {
                        Log.i("Termant", "voice preview: app not opened: " + e.getClass().getSimpleName());
                    }
                    final boolean ready = ok;
                    main.post(new Runnable() { @Override public void run() {
                        worker = null;
                        if (session == current) {
                            current.appResult(ready);
                            if (ready && !settling) evaluate.run(); else if (!ready) host.previewDone();
                        } else host.previewDone();
                    }});
                }}, "termant-voice-preview-app");
                worker.start();
                return;
            }
            final String person = current.claimPerson();
            if (!person.isEmpty()) {
                worker = new Thread(new Runnable() { @Override public void run() {
                    try {
                        screen.previewWhatsAppPerson(person, new ScreenService.PreviewGuard() {
                            @Override public boolean allowed() {
                                return current.allowPerson(person) && mayAct() && ScreenService.get() == screen;
                            }
                        });
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    } catch (Exception e) {
                        Log.i("Termant", "voice preview: contact not opened: " + e.getClass().getSimpleName());
                    } finally {
                        main.post(new Runnable() { @Override public void run() {
                            worker = null;
                            host.previewDone();
                        }});
                    }
                }}, "termant-voice-preview-contact");
                worker.start();
                return;
            }
            host.previewDone();
        }
    };
}
