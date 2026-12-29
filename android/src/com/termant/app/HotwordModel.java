package com.termant.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.security.MessageDigest;
import java.util.Locale;

/** Opt-in, app-private English KWS model. Installing it does not start a listener. */
final class HotwordModel {
    private static final String NAME = "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01";
    private static final String URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/" + NAME + ".tar.bz2";
    private static final long ARCHIVE_SIZE = 17626723L;
    private static final String ARCHIVE_SHA = "f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a";
    private static final String[][] FILES = {
        {"encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx", "1e721676515bcd42a186979733981213c66c80db680e1cc582dfedf3be76e678"},
        {"decoder-epoch-12-avg-2-chunk-16-left-64.onnx", "f61ebd3eed3773a44d088d53dfae92dbb6aec4839f4dcaee2d402414741663a3"},
        {"joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx", "eae9da0c7e1e6c6a3f4cc42d167899c388f6c6701b94cb96320e4f55df79624c"},
        {"tokens.txt", "fd2ded4050a55d2b1578870ba8697d02371980217806b7558bd0a5cc60f3ba53"},
        {"bpe.model", "c8a2a0129c4ab8e463164c142f82d25649661b122c8cd0b7aab5c9e80b90ad24"}
    };
    private static volatile boolean downloading;
    private static volatile Thread worker;
    private HotwordModel() { }
    static File directory(Context c) { return new File(c.getFilesDir(), "hotword-gigaspeech-en-v1"); }
    static boolean downloading() { return downloading; }
    static boolean present(Context c) {
        for (String[] item : FILES) if (!new File(directory(c), item[0]).isFile()) return false;
        return true; // availability only; verify hashes before a future listener opens the model
    }
    static boolean verified(Context c) throws IOException { return verified(directory(c)); }
    private static boolean verified(File dir) throws IOException {
        for (String[] item : FILES) {
            File f = new File(dir, item[0]);
            if (!f.isFile() || f.length() <= 0 || f.length() > 32L * 1024 * 1024) return false;
            try (InputStream in = new FileInputStream(f)) {
                if (!item[1].equals(digest(in, null, f.length()))) return false;
            }
        }
        return true;
    }
    static synchronized void cancel() { if (worker != null) worker.interrupt(); }
    static synchronized void download(Context context, Runnable refresh) {
        if (downloading) return;
        downloading = true;
        Context app = context.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        worker = new Thread(() -> {
            boolean ok = false;
            try (InputStream in = IndicScreenModel.openHttps(URL)) { install(app, in); ok = true; }
            catch (Exception | LinkageError | OutOfMemoryError e) {
                android.util.Log.w("Termant", "hotword model install failed: " + e.getClass().getSimpleName());
            } finally {
                synchronized (HotwordModel.class) { downloading = false; worker = null; }
                boolean result = ok;
                main.post(() -> {
                    Toast.makeText(app, result ? "Offline hotword model downloaded. Enable offline wake mode in settings." : "Offline hotword model download failed or was cancelled.", Toast.LENGTH_LONG).show();
                    if (refresh != null) refresh.run();
                });
            }
        }, "hotword-model-download");
        worker.start();
    }
    private static void install(Context context, InputStream in) throws Exception {
        File files = context.getFilesDir(), target = directory(context);
        if (target.exists()) {
            if (verified(target)) return;
            throw new IOException("existing model is incomplete; kept unchanged");
        }
        if (files.getUsableSpace() < 100L * 1024 * 1024) throw new IOException("insufficient space");
        File archive = File.createTempFile("hotword-", ".part", files);
        File stage = File.createTempFile("hotword-stage-", ".tmp", files);
        if (!stage.delete() || !stage.mkdir()) { archive.delete(); throw new IOException("cannot stage model"); }
        try {
            try (FileOutputStream out = new FileOutputStream(archive)) {
                if (!ARCHIVE_SHA.equals(digest(in, out, ARCHIVE_SIZE))) throw new IOException("archive checksum");
                out.getFD().sync();
            }
            boolean[] seen = new boolean[FILES.length];
            try (TarArchiveInputStream tar = new TarArchiveInputStream(new BZip2CompressorInputStream(new FileInputStream(archive)))) {
                for (TarArchiveEntry entry; (entry = tar.getNextTarEntry()) != null;) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                    String name = entry.getName();
                    while (name.startsWith("./")) name = name.substring(2);
                    for (int i = 0; i < FILES.length; i++) {
                        if (!name.equals(NAME + "/" + FILES[i][0])) continue;
                        if (seen[i] || !entry.isFile() || entry.getSize() <= 0 || entry.getSize() > 32L * 1024 * 1024)
                            throw new IOException("invalid model entry");
                        try (FileOutputStream out = new FileOutputStream(new File(stage, FILES[i][0]))) {
                            if (!FILES[i][1].equals(digest(tar, out, entry.getSize()))) throw new IOException("model checksum");
                            out.getFD().sync();
                        }
                        seen[i] = true;
                    }
                }
            }
            for (boolean found : seen) if (!found) throw new IOException("missing model entry");
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            if (target.exists() || !stage.renameTo(target)) throw new IOException("cannot publish model");
        } finally {
            archive.delete();
            for (String[] item : FILES) new File(stage, item[0]).delete();
            stage.delete();
        }
    }
    private static String digest(InputStream in, FileOutputStream out, long expected) throws IOException {
        MessageDigest md;
        try { md = MessageDigest.getInstance("SHA-256"); } catch (Exception e) { throw new IOException(e); }
        byte[] buf = new byte[32768]; long count = 0;
        for (int n; (n = in.read(buf)) != -1;) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            if (n == 0 || (count += n) > expected) throw new IOException("invalid model length");
            md.update(buf, 0, n); if (out != null) out.write(buf, 0, n);
        }
        if (count != expected) throw new IOException("incomplete model");
        StringBuilder result = new StringBuilder(64);
        for (byte b : md.digest()) result.append(String.format(Locale.ROOT, "%02x", b & 255));
        return result.toString();
    }
}
