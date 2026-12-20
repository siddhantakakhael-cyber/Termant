package com.termant.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/** Download-once multilingual streaming model. No speech is sent to the network. */
final class NemotronModel {
    static final String ARCHIVE = "sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-560ms-int8-2026-06-11";
    static final String URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/" + ARCHIVE + ".tar.bz2";
    static final long BYTES = 475_271_763L;
    static final String SHA = "c6bf5e0df765f9d5b43bc9e0536d4b4b3e7d40bdf5ecf13e45f134c51c05ae3a";
    static final String[] FILES = {"encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"};
    // Keep upstream provenance and licensing notices when present in the archive.
    private static final String[] STORED_FILES = {"encoder.int8.onnx", "decoder.int8.onnx",
            "joiner.int8.onnx", "tokens.txt", "README.md", "LICENSE", "LICENSE.txt", "NOTICE"};
    private static final long SPACE = 1500L * 1024 * 1024;
    private static final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile boolean downloading;
    private static volatile int percent;
    private static volatile String error;

    private NemotronModel() { }
    static File dir(Context c) { return new File(c.getFilesDir(), "nemotron-3.5-560ms"); }
    static boolean installed(Context c) {
        File d = dir(c);
        for (String name : FILES) if (!new File(d, name).isFile() || new File(d, name).length() == 0) return false;
        return true;
    }
    static boolean downloading() { return downloading; }
    static int percent() { return percent; }
    static String error() { return error; }
    static void addListener(Runnable r) { listeners.add(r); }
    static void removeListener(Runnable r) { listeners.remove(r); }
    private static void changed() { main.post(() -> { for (Runnable r : listeners) r.run(); }); }

    static synchronized void download(Context c) {
        if (downloading || installed(c)) return;
        downloading = true;
        percent = 0;
        error = null;
        changed();
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try { install(app); }
            catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                Log.w("Termant", "offline speech download failed: " + error);
            } finally { downloading = false; changed(); }
        }, "nemotron-download").start();
    }

    private static void install(Context c) throws Exception {
        File files = c.getFilesDir();
        if (files.getUsableSpace() < SPACE) throw new IOException("At least 1.5 GiB free space is required");
        File part = new File(files, "nemotron.tar.bz2.part");
        File stage = new File(files, "nemotron-model.tmp");
        delete(stage);
        HttpURLConnection conn = (HttpURLConnection) new URL(URL).openConnection();
        conn.setConnectTimeout(30_000);
        conn.setReadTimeout(60_000);
        conn.setRequestProperty("User-Agent", "Termant");
        try {
            if (conn.getResponseCode() != 200) throw new IOException("Model host returned " + conn.getResponseCode());
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long total = 0;
            int last = -1;
            try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) != -1;) {
                    total += n;
                    if (total > BYTES) throw new IOException("Download has unexpected size");
                    out.write(buf, 0, n); digest.update(buf, 0, n);
                    int p = (int) (total * 90 / BYTES);
                    if (p != last) { percent = p; last = p; changed(); }
                }
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
            if (total != BYTES || !SHA.equals(hex.toString())) throw new IOException("Model checksum mismatch");
            if (!stage.mkdirs()) throw new IOException("Cannot create model directory");
            boolean[] found = new boolean[STORED_FILES.length];
            try (TarArchiveInputStream tar = new TarArchiveInputStream(
                    new BZip2CompressorInputStream(new FileInputStream(part)))) {
                TarArchiveEntry entry;
                byte[] buf = new byte[65536];
                while ((entry = tar.getNextTarEntry()) != null) {
                    if (!entry.isFile()) continue;
                    String path = entry.getName();
                    while (path.startsWith("./")) path = path.substring(2);
                    for (int i = 0; i < STORED_FILES.length; i++) {
                        if (!path.equals(ARCHIVE + "/" + STORED_FILES[i])) continue;
                        if (found[i] || entry.getSize() <= 0 || entry.getSize() > 900_000_000L)
                            throw new IOException("Invalid model entry");
                        try (FileOutputStream out = new FileOutputStream(new File(stage, STORED_FILES[i]))) {
                            for (int n; (n = tar.read(buf)) != -1;) out.write(buf, 0, n);
                        }
                        found[i] = true;
                    }
                }
            }
            for (int i = 0; i < FILES.length; i++)
                if (!found[i]) throw new IOException("Model archive is incomplete");
            File target = dir(c);
            if (target.exists()) delete(target);
            if (!stage.renameTo(target)) throw new IOException("Cannot install offline model");
            percent = 100;
        } finally {
            conn.disconnect();
            part.delete();
            delete(stage);
        }
    }
    private static void delete(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) delete(child);
        file.delete();
    }
}
