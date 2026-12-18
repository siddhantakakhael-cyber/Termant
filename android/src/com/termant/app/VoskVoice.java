package com.termant.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.vosk.Model;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The Hindi Vosk model that lets the wake word and the ear hear on the phone
 * itself: no network, no speech service, nothing said leaves the device. The
 * model is downloaded once from Alpha Cephei's own list (42 MB, checked
 * against the published SHA-256), unpacked into the app's files, and loaded
 * into memory the first time it is needed — warmed up in the background when
 * the service starts, so the first word does not wait for it.
 *
 * <p>The recognizer's native libraries are not here: the build fetches them
 * from Maven Central (see tools/fetch_vosk.py). When they are missing, or the
 * model is not downloaded, everything falls back to the phone's own speech
 * service — this class never makes the app fail, it only adds an ear.
 */
final class VoskVoice {

    /** The model as Alpha Cephei publishes it, and the digest they publish with mirrors. */
    static final String MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-hi-0.22.zip";
    static final String MODEL_SHA = "7c50a10866889f0ac21d912c20537a055a597ed09fc1d3e5bcd798f9f0017e48";
    static final long MODEL_BYTES = 44_458_845L;
    /** The zip, the unpacked model, and a margin: it needs room before it starts. */
    static final long NEEDS_BYTES = 150L * 1024 * 1024;

    static final int NONE = 0, DOWNLOADING = 1, READY = 2;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();

    /** Set while the download runs; the percent is -1 before it is known. */
    private static volatile boolean fetching;
    private static volatile int percent = -1;
    /** The last download's complaint, cleared by the next attempt. */
    private static volatile String error;
    /** The loaded model; loaded at most once, then it stays for the app's life. */
    private static Model model;
    private static boolean preloading;

    private VoskVoice() {
    }

    // ------------------------------------------------------------ what is on the phone

    /** Where the model lives once unpacked: files/vosk-hi/{am,conf,graph,lang}. */
    static File dir(Context c) {
        return new File(c.getFilesDir(), "vosk-hi");
    }

    /** Whether the model is unpacked; am/final.mdl is in every Vosk model. */
    static boolean installed(Context c) {
        return new File(new File(dir(c), "am"), "final.mdl").isFile();
    }

    static int state(Context c) {
        if (fetching) return DOWNLOADING;
        return installed(c) ? READY : NONE;
    }

    /** The row's words while it downloads: "Downloading 37%". */
    static String progressText(Context c) {
        return c.getString(R.string.offline_downloading)
                + (percent > 0 ? " " + Math.min(percent, 99) + "%" : "\u2026");
    }

    static String error() {
        return error;
    }

    /** The offline ear is on and its model is here: the engine to hear with. */
    static boolean usable(Context c) {
        return Config.offlineVoice(c) && installed(c);
    }

    // ------------------------------------------------------------ the model itself

    /**
     * The loaded model, loading it now if that is where the first call lands.
     * The load reads about 42 MB, so the service warms it in the background
     * (preload) before anyone asks.
     */
    static synchronized Model model(Context c) throws IOException {
        if (model != null) return model;
        if (!installed(c)) throw new IOException("the offline model is not downloaded");
        long at = System.currentTimeMillis();
        model = new Model(dir(c).getAbsolutePath());
        Log.i("Termant", "vosk: model loaded in " + (System.currentTimeMillis() - at) + " ms");
        return model;
    }

    /** Loads the model off the main thread; a second call while it runs does nothing. */
    static void preload(final Context c) {
        synchronized (VoskVoice.class) {
            if (preloading || model != null) return;
            preloading = true;
        }
        final Context app = c.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    model(app);
                } catch (Throwable t) {
                    Log.i("Termant", "vosk: the model will not load: " + t);
                }
            }
        }, "vosk-model").start();
    }

    // ------------------------------------------------------------ the download

    /** Downloads the model once; while it runs the row shows the percent. */
    static void download(final Context c) {
        synchronized (VoskVoice.class) {
            if (fetching || installed(c)) return;
            fetching = true;
            percent = -1;
            error = null;
        }
        changed();
        final Context app = c.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    fetch(app);
                    Log.i("Termant", "vosk: model ready");
                    if (Config.offlineVoice(app)) preload(app);
                } catch (Throwable t) {
                    error = String.valueOf(t.getMessage() == null ? t : t.getMessage());
                    Log.i("Termant", "vosk: download failed: " + error);
                } finally {
                    fetching = false;
                    changed();
                }
            }
        }, "vosk-download").start();
    }

    /** The whole trip: the zip in, checked by digest, then unpacked and swapped in. */
    private static void fetch(Context c) throws Exception {
        File files = c.getFilesDir();
        if (files.getUsableSpace() < NEEDS_BYTES) {
            throw new IOException("not enough free space for the model");
        }
        File part = new File(files, "vosk-hi.zip.part");
        downloadZip(part);
        File staged = new File(files, "vosk-hi.tmp");
        delete(staged);
        unpack(part, staged);
        part.delete();
        if (!new File(new File(staged, "am"), "final.mdl").isFile()) {
            delete(staged);
            throw new IOException("the model has no acoustic model inside");
        }
        File here = dir(c);
        delete(here);
        if (!staged.renameTo(here)) {
            delete(staged);
            throw new IOException("the model could not be moved into place");
        }
        percent = 100;
        changed();
    }

    /** Streams the zip to disk, hashing as it goes; the digest is the truth. */
    private static void downloadZip(File part) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(MODEL_URL).openConnection();
        conn.setConnectTimeout(20_000);
        conn.setReadTimeout(30_000);
        conn.setRequestProperty("User-Agent", "Termant");
        InputStream in = null;
        OutputStream out = null;
        try {
            if (conn.getResponseCode() != 200) {
                throw new IOException("the model host answered " + conn.getResponseCode());
            }
            in = conn.getInputStream();
            out = new FileOutputStream(part);
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[64 * 1024];
            long total = 0;
            int shown = -1;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                sha.update(buf, 0, n);
                total += n;
                int at = (int) Math.min(99, total * 100 / MODEL_BYTES);
                percent = at;
                if (at != shown && (at % 5 == 0 || at >= 99)) { // the row need not rebuild every percent
                    shown = at;
                    changed();
                }
            }
            out.close();
            out = null;
            String got = hex(sha.digest());
            if (total != MODEL_BYTES || !got.equals(MODEL_SHA)) {
                part.delete();
                throw new IOException("the download was damaged on the way (checksum mismatch)");
            }
        } finally {
            if (out != null) try { out.close(); } catch (IOException ignored) { }
            if (in != null) try { in.close(); } catch (IOException ignored) { }
            conn.disconnect();
        }
    }

    /**
     * Unzips into dest, dropping the single top folder the zip carries
     * (vosk-model-small-hi-0.22/...) so dest itself is the model directory.
     * ZipInputStream checks every entry's CRC as it reads.
     */
    private static void unpack(File zip, File dest) throws Exception {
        String top = null;
        byte[] buf = new byte[64 * 1024];
        ZipInputStream in = new ZipInputStream(new FileInputStream(zip));
        try {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                String name = entry.getName();
                if (name.startsWith("/") || name.contains("..")) {
                    throw new IOException("the zip holds a path that stays inside: " + name);
                }
                int slash = name.indexOf('/');
                if (slash <= 0) throw new IOException("the zip has a file at its top: " + name);
                String head = name.substring(0, slash);
                if (top == null) top = head;
                if (!head.equals(top)) throw new IOException("the zip has two top folders");
                String rel = name.substring(slash + 1);
                if (rel.isEmpty()) {
                    in.closeEntry();
                    continue;
                }
                File target = new File(dest, rel);
                if (entry.isDirectory()) {
                    target.mkdirs();
                } else {
                    File parent = target.getParentFile();
                    if (parent != null) parent.mkdirs();
                    OutputStream out = new FileOutputStream(target);
                    try {
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    } finally {
                        out.close();
                    }
                }
                in.closeEntry();
            }
        } finally {
            in.close();
        }
        if (top == null) throw new IOException("the zip is empty");
    }

    // ------------------------------------------------------------ the rows that follow it

    static void addListener(Runnable r) {
        listeners.add(r);
    }

    static void removeListener(Runnable r) {
        listeners.remove(r);
    }

    /** The download thread says something changed; the rows read on the main thread. */
    private static void changed() {
        main.post(new Runnable() {
            @Override
            public void run() {
                for (Runnable r : listeners) {
                    try {
                        r.run();
                    } catch (Exception e) {
                        Log.i("Termant", "vosk: a settings row would not refresh: " + e);
                    }
                }
            }
        });
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(String.format(java.util.Locale.ROOT, "%02x", b));
        return out.toString();
    }

    private static void delete(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) {
            for (File child : children) delete(child);
        }
        f.delete();
    }
}
