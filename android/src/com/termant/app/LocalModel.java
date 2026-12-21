package com.termant.app;

import android.content.Context;
import android.os.StatFs;

import org.json.JSONObject;

import java.io.File;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The model that runs on the phone itself: Qwen 3.5 4B with the refusals
 * removed (abliterated), served by llama.cpp compiled inside Termant's own
 * Ubuntu. Nothing leaves the phone while it answers, and it says no to
 * nothing. It is slower than the online models; that is the price of
 * privacy.
 *
 * <p>The pieces, all inside the guest, where they survive restarts and app
 * updates:
 * <ul>
 * <li>the engine: /opt/llama.cpp (built once from source with the guest's own cmake)</li>
 * <li>the weights: /root/models/...gguf (2.7 GB, checked against a published hash)</li>
 * <li>the server: llama-server on 127.0.0.1, only the loopback, started by the
 *     service and killed with it</li>
 * </ul>
 */
final class LocalModel {

    /** The OpenCode name of the model, "provider/model". */
    static final String MODEL_ID = "local/qwen3.5-4b";

    static final int PORT = 18114;
    static final String SERVER = "/opt/llama.cpp/build/bin/llama-server";
    static final String CLI = "/opt/llama.cpp/build/bin/llama-cli";
    static final String WEIGHTS = "/root/models/Huihui-Qwen3.5-4B-abliterated.Q4_K_M.gguf";

    static final int NONE = 0, INSTALLING = 1, READY = 2;

    /** Weights, in bytes, from the published listing (checked after the download). */
    static final long WEIGHTS_BYTES = 2_707_514_944L;
    static final String WEIGHTS_HASH = "7271e08993f5dbaf9c8fcdaf727c0fb2e42c21beea0d1f27e2a943bed4e81b64";
    static final String WEIGHTS_URL = "https://huggingface.co/mradermacher/Huihui-Qwen3.5-4B-abliterated-i1-GGUF"
            + "/resolve/main/Huihui-Qwen3.5-4B-abliterated.i1-Q4_K_M.gguf";

    /**
     * Runs inside Ubuntu. Every step asks whether its result is already there,
     * so a broken or cancelled run simply goes on from where it stopped. The
     * lines TERMANT_LOCAL step percent are the progress the settings row reads.
     * The qwen3.5 architecture needs a recent llama.cpp, so the engine is built
     * from the current source rather than an old package.
     */
    static final String INSTALL =
            "set -e\n"
            + "export DEBIAN_FRONTEND=noninteractive\n"
            + "echo TERMANT_LOCAL 1 0\n"
            + "apt-get update -qq 2>/dev/null || true\n"
            + "for t in git cmake g++ make curl ca-certificates; do command -v \"$t\" >/dev/null 2>&1 || apt-get install -y -qq \"$t\"; done\n"
            + "echo TERMANT_LOCAL 2 0\n"
            + "FLAGS='-DCMAKE_BUILD_TYPE=Release -DGGML_NATIVE=on -DLLAMA_CURL=off'\n"
            + "if [ ! -x " + SERVER + " ] || [ ! -x " + CLI + " ] || [ \"$(cat /opt/llama.cpp/build-flags 2>/dev/null)" + "\" != \"$FLAGS\" ]; then\n"
            + "  if [ ! -d /opt/llama.cpp/.git ]; then rm -rf /opt/llama.cpp; git clone --depth 1 https://github.com/ggml-org/llama.cpp /opt/llama.cpp; fi\n"
            + "  cmake -B /opt/llama.cpp/build -S /opt/llama.cpp $FLAGS >/dev/null\n"
            + "  cmake --build /opt/llama.cpp/build --config Release -j\"$(nproc)\" --target llama-server >/dev/null\n"
            + "  cmake --build /opt/llama.cpp/build --config Release -j\"$(nproc)\" --target llama-cli >/dev/null\n"
            + "  echo \"$FLAGS\" > /opt/llama.cpp/build-flags\n"
            + "fi\n"
            + "echo TERMANT_LOCAL 3 0\n"
            + LocalModelInstallScript.download(WEIGHTS, WEIGHTS_BYTES, WEIGHTS_HASH, WEIGHTS_URL)
            + "echo TERMANT_LOCAL 4 0\n"
            + "mkdir -p \"$HOME/.cache/termant\"\n"
            + "if ! " + CLI + " -m " + WEIGHTS + " -c 2048 --threads 2 -p 'Reply with exactly: OK' -n 24 --no-display-prompt --reasoning off >\"$HOME/.cache/termant/local-test.out\" 2>&1; then exit 1; fi\n"
            + "echo TERMANT_LOCAL 5 100\n";

    private static volatile int state = NONE;
    private static volatile int step;
    private static volatile int percent;
    private static volatile Process installProcess;
    private static volatile Process cancelledInstall;
    private static volatile Process serverProcess;
    private static volatile boolean removing;
    private static final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    private LocalModel() {
    }

    /** The state, from the settings the phone kept (a download survives restarts). */
    static synchronized int state(Context c) {
        if (state == NONE) state = c.getSharedPreferences("termant", Context.MODE_PRIVATE).getInt("local_state", NONE);
        return state;
    }

    private static synchronized void state(Context c, int s) {
        state = s;
        c.getSharedPreferences("termant", Context.MODE_PRIVATE).edit().putInt("local_state", s).apply();
        change();
    }

    /** Which step it is in and how far: for the settings row and the dialog. */
    static String progressText(Context c) {
        Context a = c.getApplicationContext();
        String name;
        switch (step) {
            case 2: name = a.getString(R.string.local_step_build); break;
            case 3: name = a.getString(R.string.local_step_download); break;
            case 4: name = a.getString(R.string.local_step_test); break;
            case 5: name = a.getString(R.string.local_step_done); break;
            default: name = a.getString(R.string.local_step_tools);
        }
        return name + (percent > 0 ? " · " + percent + "%" : "");
    }

    static boolean isReady(Context c) {
        File root = Ubuntu.rootfs(c);
        File weights = new File(root, WEIGHTS.substring(1));
        File server = new File(root, SERVER.substring(1));
        return state(c) == READY && weights.isFile() && weights.length() == WEIGHTS_BYTES && server.isFile();
    }

    /** Watch the changes; the listener may be called from a worker thread. */
    static void addListener(Runnable r) {
        listeners.add(r);
    }

    static void removeListener(Runnable r) {
        listeners.remove(r);
    }

    private static void change() {
        for (Runnable r : listeners) {
            try {
                r.run();
            } catch (Exception ignored) {
            }
        }
    }

    /** Whether the phone can hold the install right now. */
    static boolean hasRoom(Context c) {
        try {
            StatFs fs = new StatFs(Ubuntu.rootfs(c).getPath());
            File root = Ubuntu.rootfs(c);
            File weights = new File(root, WEIGHTS.substring(1));
            boolean engineReady = new File(root, SERVER.substring(1)).isFile()
                    && new File(root, CLI.substring(1)).isFile();
            long need = LocalModelInstallScript.requiredBytes(WEIGHTS_BYTES, weights.length(), engineReady);
            return (long) fs.getAvailableBlocks() * fs.getBlockSize() >= need;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Starts (or goes on with) the install. Returns false when there is not
     * enough room; otherwise it runs in the background and reports through the
     * listeners, READY when the first words have come.
     */
    static synchronized boolean start(Context c) {
        if (installProcess != null && installProcess.isAlive()) return true;
        if (!hasRoom(c)) return false;
        state(c, INSTALLING);
        c.getSharedPreferences("termant", Context.MODE_PRIVATE).edit().putBoolean("local_install_failed", false).apply();
        step = 0;
        percent = 0;
        try {
            Ubuntu.prepareHost(c);
            ProcessBuilder pb = new ProcessBuilder(Ubuntu.command(c, "/bin/bash", "-c", INSTALL));
            java.util.Map<String, String> env = pb.environment();
            env.clear();
            for (String e : Ubuntu.hostEnvironment(c)) {
                int i = e.indexOf('=');
                env.put(e.substring(0, i), e.substring(i + 1));
            }
            pb.redirectErrorStream(true);
            final Context app = c.getApplicationContext();
            final Process me = pb.start();
            installProcess = me;
            me.getOutputStream().close();
            new Thread("termant-local-install") {
                @Override
                public void run() {
                    try {
                        Reader in = new InputStreamReader(me.getInputStream(), StandardCharsets.UTF_8);
                        char[] buf = new char[4096];
                        StringBuilder line = new StringBuilder();
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            line.append(buf, 0, n);
                            int nl;
                            while ((nl = line.indexOf("\n")) >= 0) {
                                if (installProcess == me) handle(line.substring(0, nl).trim());
                                line.delete(0, nl + 1);
                            }
                        }
                        // a cancelled run may have a newer one going on: only the run that
                        // is still the one to know may announce the model as ready
                        finishInstall(app, me, me.waitFor() == 0);
                    } catch (Exception e) {
                        android.util.Log.e("Termant", "local model install failed", e);
                        finishInstall(app, me, false);
                    }
                }
            }.start();
            return true;
        } catch (Exception e) {
            android.util.Log.e("Termant", "local model install: " + e);
            c.getSharedPreferences("termant", Context.MODE_PRIVATE).edit().putBoolean("local_install_failed", true).apply();
            change();
            return false;
        }
    }

    private static synchronized void finishInstall(Context c, Process me, boolean success) {
        if (installProcess != me) return;
        installProcess = null;
        boolean cancelled = cancelledInstall == me;
        cancelledInstall = null;
        File root = Ubuntu.rootfs(c);
        File weights = new File(root, WEIGHTS.substring(1));
        if (success && weights.isFile() && weights.length() == WEIGHTS_BYTES
                && new File(root, SERVER.substring(1)).isFile()) {
            c.getSharedPreferences("termant", Context.MODE_PRIVATE).edit().putBoolean("local_install_failed", false).apply();
            state(c, READY);
        } else {
            c.getSharedPreferences("termant", Context.MODE_PRIVATE).edit().putBoolean("local_install_failed", !cancelled).apply();
            android.util.Log.w("Termant", "local model installation stopped at step " + step);
            change();
        }
    }

    static boolean installFailed(Context c) {
        return c.getSharedPreferences("termant", Context.MODE_PRIVATE).getBoolean("local_install_failed", false);
    }

    private static void handle(String l) {
        if (!l.startsWith("TERMANT_LOCAL ")) return;
        String[] p = l.split(" ");
        if (p.length < 3) return;
        try {
            step = Integer.parseInt(p[1]);
            percent = Integer.parseInt(p[2]);
        } catch (NumberFormatException ignored) {
            return;
        }
        change();
    }

    /** The download is going on at this moment (the app could have restarted in the middle). */
    static synchronized boolean installRunning() {
        return installProcess != null && installProcess.isAlive();
    }

    /** Stops the install; the partial download stays, and the next start goes on from it. */
    static synchronized void cancelInstall() {
        if (installProcess != null) {
            cancelledInstall = installProcess;
            installProcess.destroy();
        }
        change();
    }

    /**
     * The server, up and able to answer, or false when it cannot start in the
     * time. It loads the weights into memory, which takes a minute or two on
     * the first message after a restart. The waiting must not hold the lock:
     * the settings row reads the state on the screen's thread.
     */
    static boolean ensureServer(Context c) {
        return ensureServer(c, 150_000);
    }

    /** The same, waiting at most waitMs: a line with another model in it has no use for 150 seconds. */
    static boolean ensureServer(Context c, long waitMs) {
        if (!isReady(c)) return false;
        if (healthy()) return true;
        synchronized (LocalModel.class) {
            if (serverProcess == null || !serverProcess.isAlive()) {
                if (!startServer(c)) return false;
            }
        }
        long until = System.currentTimeMillis() + waitMs;
        while (System.currentTimeMillis() < until) {
            if (healthy()) return true;
            synchronized (LocalModel.class) {
                if (serverProcess == null || !serverProcess.isAlive()) return false;
            }
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    /** The top-speed cores of this phone, for --threads: the slow ones only wait and cool. */
    static int fastCores() {
        try {
            File cpu = new File("/sys/devices/system/cpu");
            File[] cores = cpu.listFiles();
            if (cores != null) {
                long top = 0;
                for (File core : cores) {
                    long f = maxFreq(new File(core, "cpufreq/cpuinfo_max_freq"));
                    if (f > top) top = f;
                }
                int n = 0;
                for (File core : cores) {
                    if (maxFreq(new File(core, "cpufreq/cpuinfo_max_freq")) == top) n++;
                }
                if (n > 0) return n;
            }
        } catch (Exception e) {
            // the frequency tables are not here
        }
        int all = Runtime.getRuntime().availableProcessors();
        return all > 0 ? Math.min(8, all) : 4;
    }

    private static long maxFreq(File f) {
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f))) {
            byte[] buf = new byte[32];
            int n = in.read(buf);
            return Long.parseLong(new String(buf, 0, n, java.nio.charset.StandardCharsets.US_ASCII).trim());
        } catch (Exception e) {
            return -1;
        }
    }

    /** One server at most; called with the lock. */
    private static boolean startServer(Context c) {
        try {
            Ubuntu.prepareHost(c);
            ProcessBuilder pb = new ProcessBuilder(Ubuntu.command(c,
                    SERVER, "-m", WEIGHTS, "--alias", "qwen3.5-4b", "--jinja", "--host", "127.0.0.1", "--port", String.valueOf(PORT),
                    "--ctx-size", String.valueOf(Config.localCtx(c)),
                    "--threads", String.valueOf(fastCores()),
                    "--reasoning", "off", "--parallel", "1"));
            java.util.Map<String, String> env = pb.environment();
            env.clear();
            for (String e : Ubuntu.hostEnvironment(c)) {
                int i = e.indexOf('=');
                env.put(e.substring(0, i), e.substring(i + 1));
            }
            pb.redirectErrorStream(true);
            pb.redirectOutput(new java.io.File(c.getFilesDir(), "local-server.log"));
            serverProcess = pb.start();
            serverProcess.getOutputStream().close();
            return true;
        } catch (Exception e) {
            android.util.Log.e("Termant", "local model server: " + e);
            return false;
        }
    }

    private static boolean healthy() {
        try {
            HttpURLConnection h = (HttpURLConnection) new URL("http://127.0.0.1:" + PORT + "/health").openConnection(java.net.Proxy.NO_PROXY);
            h.setConnectTimeout(1500);
            h.setReadTimeout(3000);
            int code = h.getResponseCode();
            h.disconnect();
            return code == 200;
        } catch (Exception e) {
            return false;
        }
    }

    /** What the OpenCode setting must say for the model to be reachable. */
    static JSONObject opencodeProvider() {
        JSONObject m = new JSONObject();
        try {
            m.put("npm", "@ai-sdk/openai-compatible");
            m.put("name", "Local");
            m.put("options", new JSONObject()
                    .put("baseURL", "http://127.0.0.1:" + PORT + "/v1")
                    .put("apiKey", "local"));
            m.put("models", new JSONObject().put("qwen3.5-4b",
                    new JSONObject().put("name", "Qwen 3.5 4B, on this phone")));
        } catch (Exception ignored) {
        }
        return m;
    }

    /** The server and the install, both gone. Called when the service stops. */
    static synchronized void shutdown() {
        if (installProcess != null) installProcess.destroy();
        if (serverProcess != null) serverProcess.destroy();
        installProcess = null;
        serverProcess = null;
    }

    /** The engine and the weights, both deleted; the setting goes back to none. In the background: deleting 2.7 GB must not hold up the screen. */
    static synchronized void remove(final Context c) {
        if (removing) return;
        removing = true;
        final Context app = c.getApplicationContext();
        shutdown();
        new Thread("termant-local-remove") {
            @Override
            public void run() {
                try {
                    Ubuntu.prepareHost(app);
                    ProcessBuilder pb = new ProcessBuilder(Ubuntu.command(app, "/bin/bash", "-c",
                            "rm -rf /opt/llama.cpp " + WEIGHTS));
                    java.util.Map<String, String> env = pb.environment();
                    env.clear();
                    for (String e : Ubuntu.hostEnvironment(app)) {
                        int i = e.indexOf('=');
                        env.put(e.substring(0, i), e.substring(i + 1));
                    }
                    pb.redirectErrorStream(true);
                    Process p = pb.start();
                    p.getOutputStream().close();
                    p.waitFor();
                } catch (Exception ignored) {
                }
                state(app, NONE);
                step = 0;
                percent = 0;
                removing = false;
            }
        }.start();
    }
}
