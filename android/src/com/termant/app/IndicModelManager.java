package com.termant.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.io.File;

/** Explicitly requested Hindi model download; existing voice files are untouched. */
final class IndicModelManager {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean downloading, cancelling;
    private static volatile int percent;
    private static Thread worker;
    private IndicModelManager() { }

    /** Cheap UI check only; HindiScreenVoice checks full hashes before opening the mic. */
    static boolean present(Context context) {
        File dir = IndicScreenModel.directory(context.getFilesDir());
        for (IndicScreenModel.Entry e : IndicScreenModel.FILES) {
            File f = new File(dir, e.name);
            if (!f.isFile() || f.length() != e.bytes) return false;
        }
        return true;
    }
    static boolean downloading() { return downloading; }
    static boolean cancelling() { return cancelling; }
    static int percent() { return percent; }
    private static void refresh() {
        MAIN.post(() -> {
            TermService service = TermService.get();
            if (service != null) service.refreshNotification();
        });
    }
    static synchronized void cancel() {
        if (worker == null) return;
        cancelling = true;
        worker.interrupt();
        refresh();
    }
    static synchronized void download(Context context) {
        if (downloading) return;
        downloading = true; cancelling = false; percent = 0;
        Context app = context.getApplicationContext();
        worker = new Thread(() -> {
            int message = R.string.screen_hindi_error;
            try {
                IndicScreenModel.install(app.getFilesDir(), (bytes, total) -> {
                    int next = (int) Math.min(99, bytes * 99.0 / total);
                    if (next != percent) { percent = next; refresh(); }
                });
                message = R.string.screen_hindi_ready;
            } catch (Exception | LinkageError | OutOfMemoryError e) {
                Log.w("Termant", "Hindi screen model download failed: " + e.getClass().getSimpleName());
                String reason = e.getMessage();
                if (cancelling || Thread.currentThread().isInterrupted()) message = R.string.screen_hindi_cancelled;
                else if (reason != null && reason.contains("existing Hindi model")) message = R.string.screen_hindi_existing;
                else if (reason != null && reason.contains("free space")) message = R.string.screen_hindi_space;
            } finally {
                synchronized (IndicModelManager.class) { downloading = false; cancelling = false; worker = null; }
                refresh();
                final int shown = message;
                MAIN.post(() -> Toast.makeText(app, shown, Toast.LENGTH_LONG).show());
            }
        }, "screen-hindi-download");
        worker.start();
        refresh();
    }
}
