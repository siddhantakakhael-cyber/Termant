package com.termant.app;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;

/** Best-effort daily list refresh. It never changes the user's selected model or keys. */
public final class ModelCatalogJob extends JobService {
    private static final int ID = 723120;
    private static final long DAY = 24L * 60 * 60 * 1000;
    private static final long RETRY = 60L * 60 * 1000;
    private static final Object LOCK = new Object();
    private static Thread worker;
    private Thread jobWorker;

    static void schedule(Context context) {
        Context c = context.getApplicationContext();
        JobScheduler scheduler = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        try {
            if (scheduler != null && scheduler.getPendingJob(ID) == null) {
                JobInfo job = new JobInfo.Builder(ID, new ComponentName(c, ModelCatalogJob.class))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(DAY).setPersisted(true).build();
                scheduler.schedule(job);
            }
        } catch (RuntimeException e) {
            android.util.Log.w("Termant", "daily model job not scheduled", e);
        }
        refresh(c, false, null, null);
    }

    private static boolean refresh(Context c, boolean force, ModelCatalogJob service, JobParameters params) {
        if (!Ubuntu.isInstalled(c)) return false;
        SharedPreferences prefs = c.getSharedPreferences("termant", Context.MODE_PRIVATE);
        synchronized (LOCK) {
            if (worker != null) return false;
            long now = System.currentTimeMillis();
            long success = prefs.getLong("models_refreshed_at", 0);
            long attempted = prefs.getLong("models_attempted_at", 0);
            if (!force && now >= success && now - success < DAY) return false;
            if (now >= attempted && now - attempted < RETRY) return false;
            prefs.edit().putLong("models_attempted_at", now).apply();
            worker = new Thread(() -> {
                try {
                    java.util.List<String> found = Chat.fetchModels(c);
                    if (found != null && !Thread.currentThread().isInterrupted()) {
                        Config.setCachedModels(c, found);
                        prefs.edit().putLong("models_refreshed_at", System.currentTimeMillis()).apply();
                        android.util.Log.i("Termant", "daily model catalog refreshed (existing selection kept)");
                    }
                } finally {
                    synchronized (LOCK) { if (worker == Thread.currentThread()) worker = null; }
                    if (service != null && !Thread.currentThread().isInterrupted()) service.jobFinished(params, false);
                }
            }, "termant-daily-models");
            if (service != null) service.jobWorker = worker;
            worker.start();
            return true;
        }
    }

    @Override public boolean onStartJob(JobParameters params) {
        return refresh(getApplicationContext(), true, this, params);
    }

    @Override public boolean onStopJob(JobParameters params) {
        Thread task = jobWorker;
        if (task != null) task.interrupt();
        return true;
    }
}
