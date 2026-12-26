package com.termant.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;

/** Separate, opt-in local-only tap planner; never replaces the chat model. */
final class SmallScreenModel {
    static final int PORT = 18115;
    private static final String WEIGHTS = "/root/models/termant-screen-qwen2.5-0.5b-q4_k_m.gguf";
    private static final long BYTES = 491400032L;
    private static final String HASH = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db";
    private static final String URL = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67/qwen2.5-0.5b-instruct-q4_k_m.gguf";
    private static final String SRC = "/opt/termant-screen-llama";
    private static final String SERVER = SRC + "/build/bin/llama-server";
    private static final String COMMIT = "b580dc116e822c85138c7dfcfc396ec60645cb23";
    private static Process server, installer;
    private static boolean installing;
    private SmallScreenModel() { }

    static synchronized boolean installing() { return installing; }
    static boolean ready(Context c) {
        File root = Ubuntu.rootfs(c);
        File model = new File(root, WEIGHTS.substring(1));
        boolean engine = new File(root, SERVER.substring(1)).isFile()
                || new File(root, LocalModel.SERVER.substring(1)).isFile();
        return c.getSharedPreferences("termant", 0).getBoolean("screen_small_verified", false)
                && model.isFile() && model.length() == BYTES && engine;
    }

    /** Explicitly requested download. An incomplete model or source tree is retained. */
    static synchronized boolean install(Context context, Runnable done) {
        if (installing || !Ubuntu.isInstalled(context)) return false;
        installing = true;
        Context c = context.getApplicationContext();
        new Thread(() -> {
            boolean ok = false;
            try {
                Ubuntu.prepareHost(c);
                String script = "set -e\nexport DEBIAN_FRONTEND=noninteractive\n"
                        + "if [ ! -x " + LocalModel.SERVER + " ] && [ ! -x " + SERVER + " ]; then\n"
                        + " apt-get update -qq 2>/dev/null || true\n"
                        + " for t in git cmake g++ make curl ca-certificates; do command -v \"$t\" >/dev/null 2>&1 || apt-get install -y -qq \"$t\"; done\n"
                        + " if [ ! -d " + SRC + "/.git ]; then [ ! -e " + SRC + " ] || exit 1; git clone --depth 1 --no-checkout https://github.com/ggml-org/llama.cpp " + SRC + "; fi\n"
                        + " cd " + SRC + "; git fetch --depth 1 origin " + COMMIT + "; git checkout --detach " + COMMIT + "\n"
                        + " cmake -B build -S . -DCMAKE_BUILD_TYPE=Release -DGGML_NATIVE=on -DLLAMA_CURL=off\n"
                        + " cmake --build build --config Release -j\"$(nproc)\" --target llama-server\nfi\n"
                        + LocalModelInstallScript.download(WEIGHTS, BYTES, HASH, URL);
                ProcessBuilder pb = new ProcessBuilder(Ubuntu.command(c, "/bin/bash", "-c", script));
                environment(pb, c);
                pb.redirectErrorStream(true);
                pb.redirectOutput(new File(c.getFilesDir(), "screen-small-install.log"));
                Process p = pb.start();
                synchronized (SmallScreenModel.class) { installer = p; }
                p.getOutputStream().close();
                ok = p.waitFor() == 0;
                if (ok) c.getSharedPreferences("termant", 0).edit().putBoolean("screen_small_verified", true).apply();
            } catch (Exception e) {
                android.util.Log.e("Termant", "small screen model installation failed", e);
            } finally {
                synchronized (SmallScreenModel.class) { installer = null; installing = false; }
                final boolean result = ok;
                new Handler(Looper.getMainLooper()).post(() -> {
                    android.widget.Toast.makeText(c, result ? R.string.screen_small_ready : R.string.screen_small_failed,
                            android.widget.Toast.LENGTH_LONG).show();
                    if (done != null) done.run();
                });
            }
        }, "screen-small-install").start();
        return true;
    }

    private static void environment(ProcessBuilder pb, Context c) throws Exception {
        Map<String, String> env = pb.environment(); env.clear();
        for (String e : Ubuntu.hostEnvironment(c)) {
            int i = e.indexOf('='); env.put(e.substring(0, i), e.substring(i + 1));
        }
    }

    /** The separate loopback server is only started for screen-only mode. */
    static boolean ensure(Context c, ScreenService.PreviewGuard guard) {
        if (!ready(c) || !guard.allowed()) return false;
        synchronized (SmallScreenModel.class) {
            if (!guard.allowed()) return false;
            if (server == null || !server.isAlive()) {
                try {
                    Ubuntu.prepareHost(c);
                    String executable = new File(Ubuntu.rootfs(c), SERVER.substring(1)).isFile() ? SERVER : LocalModel.SERVER;
                    ProcessBuilder pb = new ProcessBuilder(Ubuntu.command(c, executable, "-m", WEIGHTS,
                            "--alias", "screen-small", "--jinja", "--host", "127.0.0.1", "--port", String.valueOf(PORT),
                            "--ctx-size", "1024", "--threads", String.valueOf(Math.min(4, LocalModel.fastCores())), "--parallel", "1"));
                    environment(pb, c);
                    pb.redirectErrorStream(true); pb.redirectOutput(new File(c.getFilesDir(), "screen-small-server.log"));
                    server = pb.start(); server.getOutputStream().close();
                } catch (Exception e) { android.util.Log.e("Termant", "small screen model start failed", e); return false; }
            }
        }
        long deadline = android.os.SystemClock.elapsedRealtime() + 30000;
        while (!Thread.currentThread().isInterrupted() && guard.allowed() && android.os.SystemClock.elapsedRealtime() < deadline) {
            Process p;
            synchronized (SmallScreenModel.class) { p = server; }
            if (p == null || !p.isAlive()) return false;
            HttpURLConnection h = null;
            try {
                h = (HttpURLConnection) new URL("http://127.0.0.1:" + PORT + "/health").openConnection(java.net.Proxy.NO_PROXY);
                h.setConnectTimeout(500); h.setReadTimeout(500);
                if (h.getResponseCode() == 200) return true;
            } catch (Exception ignored) { } finally { if (h != null) h.disconnect(); }
            try { Thread.sleep(250); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        }
        return false;
    }
    static synchronized void stop() {
        if (server != null) { server.destroyForcibly(); server = null; }
    }
}
