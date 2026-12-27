package com.termant.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * The voice call of this phone. The gvoice server runs inside Ubuntu
 * (python3 gvoice/server.py 8765) and lives as long as the process does;
 * a wake lock is held with it so the phone going to sleep does not kill
 * the server and a call that was on its way in. One instance for the
 * process: the activity comes and goes, the line stays up.
 */
final class Gvoice {

    static final int PORT = 8765;
    static final String BASE = "http://127.0.0.1:" + PORT;

    private static Gvoice instance;

    static synchronized Gvoice of(Context app) {
        if (instance == null) instance = new Gvoice(app.getApplicationContext());
        return instance;
    }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();
    private Process server;
    private PowerManager.WakeLock awake;
    private Watch watchHost;
    private Thread watchThread;
    private volatile boolean polling;

    private Gvoice(Context context) {
        this.context = context;
    }

    // ------------------------------------------------- the server

    /** Whether the server answers right now. */
    boolean ping() {
        return get("/ping") != null;
    }

    /**
     * Starts the server inside Ubuntu if it is not running, and waits a little
     * for it to come up. Must be called from a worker thread.
     */
    boolean ensureRunning() {
        synchronized (lock) {
            if (!ping()) {
                boolean alive = false;
                if (server != null) {
                    try {
                        server.exitValue();
                    } catch (IllegalThreadStateException running) {
                        alive = true;
                    }
                }
                if (alive) {
                    // it is up but not answering yet: fall through to the wait below
                } else {
                    try {
                        Ubuntu.prepareHost(context);
                        ProcessBuilder pb = new ProcessBuilder(Ubuntu.command(context,
                                "/usr/bin/python3", "/usr/local/lib/termant/gvoice/server.py",
                                String.valueOf(PORT)));
                        Map<String, String> env = pb.environment();
                        env.clear();
                        for (String e : Ubuntu.hostEnvironment(context)) {
                            int eq = e.indexOf('=');
                            env.put(e.substring(0, eq), e.substring(eq + 1));
                        }
                        pb.redirectErrorStream(true);
                        pb.redirectOutput(new File(context.getFilesDir(), "gvoice-server.log"));
                        server = pb.start();
                        server.getOutputStream().close();
                    } catch (Exception e) {
                        Log.e("Termant", "gvoice: cannot start the server", e);
                        return false;
                    }
                }
            }
            holdAwake(); // the line stays up while the phone sleeps
        }
        for (int i = 0; i < 80 && !ping(); i++) { // poll fast: notice the line the moment it is up
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                return false;
            }
        }
        return ping();
    }

    /** The wake lock that keeps the server's phone awake. */
    private void holdAwake() {
        if (awake != null) return;
        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        if (pm == null) return;
        try {
            awake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "termant:call");
            awake.setReferenceCounted(false);
            awake.acquire();
        } catch (Exception e) {
            awake = null;
        }
    }

    /** The process is done with the line: server, poller and wake lock all go. */
    void destroy() {
        stopWatching();
        synchronized (lock) {
            if (server != null) {
                try {
                    server.destroy();
                } catch (Exception e) {
                    // it was already gone
                }
                server = null;
            }
        }
        if (awake != null) {
            try {
                awake.release();
            } catch (Exception e) {
                // it was never acquired
            }
            awake = null;
        }
        if (instance == this) instance = null;
    }

    // ------------------------------------------------- the watch

    /** The service's half of the watch: what to do with a ring, and with its end. */
    interface Watch {
        /** A ring is coming in. stamp names this ring; the same stamp says nothing twice. */
        void onIncoming(String stamp);

        /** The ringing stopped (picked, missed, declined): clear whatever it raised. */
        void onQuiet();
    }

    private String lastRing; // the stamp already announced, so a ring is shown once
    private int misses; // ticks in a row the line did not answer; one slow tick is not quiet

    /**
     * Watches /state every 600 ms for the life of the service: a ring that
     * arrives finds the call by itself, whether the app is in front or not.
     * One ring says itself once — the server keeps ringing, and a second
     * announcement for the same stamp would reload the screen mid-ring.
     */
    void startWatching(final Watch watch) {
        if (polling) return;
        this.watchHost = watch;
        polling = true;
        Thread t = new Thread("gvoice-watch") {
            @Override
            public void run() {
                while (polling) {
                    // the ask goes from a worker thread; the screen change goes back to the main one
                    String ringing = null;
                    boolean answered = false;
                    try {
                        String body = get("/state");
                        if (body != null) {
                            answered = true;
                            JSONObject j = new JSONObject(body);
                            JSONObject call = j.isNull("call") ? null : j.optJSONObject("call");
                            if (call != null && call.optBoolean("ringing")) {
                                ringing = call.optString("t", "");
                            }
                        }
                    } catch (Exception e) {
                        // the server may be between starts; the next tick tries again
                    }
                    final Watch w = watchHost;
                    if (answered) {
                        misses = 0;
                        if (ringing == null) {
                            // the line answered and says quiet: the ring is over
                            if (lastRing != null) {
                                lastRing = null;
                                if (w != null) main.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        w.onQuiet();
                                    }
                                });
                            }
                        } else if (!ringing.equals(lastRing)) {
                            lastRing = ringing;
                            final String stamp = ringing;
                            if (w != null) main.post(new Runnable() {
                                @Override
                                public void run() {
                                    w.onIncoming(stamp);
                                }
                            });
                        }
                    } else if (lastRing != null && ++misses >= 3) {
                        // three ticks in a row without an answer: the line is gone
                        lastRing = null;
                        misses = 0;
                        if (w != null) main.post(new Runnable() {
                            @Override
                            public void run() {
                                w.onQuiet();
                            }
                        });
                    }
                    try {
                        Thread.sleep(600);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        };
        t.setDaemon(true);
        watchThread = t;
        t.start();
    }

    void stopWatching() {
        polling = false;
        if (watchThread != null) watchThread.interrupt();
    }

    // ------------------------------------------------- the screens

    /** The one-tap call, opened from the Call button. */
    String callUrl() {
        return BASE + "/?call=1&embed=1&autostart=1&persona="
                + android.net.Uri.encode(Config.persona(context));
    }

    /** The incoming screen for one ring. */
    String ringUrl(String stamp) {
        return BASE + "/?ring=1&t=" + stamp + "&miss=60&embed=1&persona="
                + android.net.Uri.encode(Config.persona(context));
    }

    // ------------------------------------------------- http

    private String get(String path) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(BASE + path).openConnection();
            c.setConnectTimeout(3000);
            c.setReadTimeout(3000);
            if (c.getResponseCode() != 200) return null;
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = in.readLine()) != null) sb.append(line);
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
