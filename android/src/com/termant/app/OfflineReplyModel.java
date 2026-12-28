package com.termant.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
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

/** User-approved download of Supertonic 3's pinned sherpa int8 export. */
final class OfflineReplyModel {
    static final String NAME = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11";
    static final String URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/" + NAME + ".tar.bz2";
    static final long ARCHIVE_BYTES = 128774318L;
    static final String ARCHIVE_SHA = "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427";
    private static final Entry[] FILES = {
        new Entry("duration_predictor.int8.onnx", 3700147L, "c3eb91414d5ff8a7a239b7fe9e34e7e2bf8a8140d8375ffb14718b1c639325db"),
        new Entry("text_encoder.int8.onnx", 36416150L, "c7befd5ea8c3119769e8a6c1486c4edc6a3bc8365c67621c881bbb774b9902ff"),
        new Entry("vector_estimator.int8.onnx", 78400833L, "20cd86fa5c6effedfda0e7cffe5b0569ca401c440a0c3a1d72bf39286c0db3fd"),
        new Entry("vocoder.int8.onnx", 25991073L, "e923d60f53f95eb1ce235f1dc33ec56d9c057823c96fa6f8acf98f32b0da6152"),
        new Entry("voice.bin", 517168L, "67d5209b0ee8ce6c74105ffbe12fe6a7628aea3b4ba2fcb308a4a67938a93ce8"),
        new Entry("unicode_indexer.bin", 262144L, "8402ca48e5189a8950138580b0fff64db6f072f24ac07cd54ba8b2fbb9883b30"),
        new Entry("tts.json", 8253L, "42078d3aef1cd43ab43021f3c54f47d2d75ceb4e75f627f118890128b06a0d09")
    };
    private static final class Entry {
        final String name, sha; final long bytes;
        Entry(String name, long bytes, String sha) { this.name = name; this.bytes = bytes; this.sha = sha; }
    }
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean downloading, cancelling, corrupt;
    private static volatile int percent;
    private static Thread worker;
    private OfflineReplyModel() { }
    static File dir(Context c) { return new File(c.getFilesDir(), "reply-supertonic-3-int8"); }
    static boolean present(Context c) {
        if (corrupt) return false;
        File d = dir(c);
        for (Entry e : FILES) if (!new File(d, e.name).isFile() || new File(d, e.name).length() != e.bytes) return false;
        return true;
    }
    static boolean downloading() { return downloading; }
    static int percent() { return percent; }
    static synchronized void cancel() {
        cancelling = true;
        if (worker != null) worker.interrupt();
    }
    static synchronized void download(Context context) {
        if (downloading) return;
        OfflineReplyVoice.evict();
        downloading = true; cancelling = false; percent = 0;
        Context app = context.getApplicationContext();
        worker = new Thread(() -> {
            int message = R.string.reply_offline_error;
            try {
                try (InputStream in = IndicScreenModel.openHttps(URL)) { install(app, in); }
                corrupt = false;
                OfflineReplyVoice.evict();
                MAIN.post(() -> { if (MainActivity.isOnScreen()) OfflineReplyVoice.prewarm(app); });
                message = R.string.reply_offline_ready;
            } catch (Exception | LinkageError | OutOfMemoryError e) {
                Log.w("Termant", "offline reply model failed: " + e.getClass().getSimpleName());
                if (cancelling || Thread.currentThread().isInterrupted()) message = R.string.reply_offline_cancelled;
            } finally {
                synchronized (OfflineReplyModel.class) { downloading = false; cancelling = false; worker = null; }
                final int result = message;
                MAIN.post(() -> Toast.makeText(app, result, Toast.LENGTH_LONG).show());
            }
        }, "reply-model-download");
        worker.start();
    }
    static boolean verified(Context c) throws IOException {
        boolean valid = verified(dir(c));
        if (!valid) corrupt = true;
        return valid;
    }
    private static boolean verified(File dir) throws IOException {
        for (Entry e : FILES) {
            File f = new File(dir, e.name);
            if (!f.isFile() || f.length() != e.bytes) return false;
            try (InputStream in = new FileInputStream(f)) {
                if (!e.sha.equals(copyDigest(in, null, e.bytes))) return false;
            }
        }
        return true;
    }
    /** Install from a stream; network access and user consent are handled by the caller. */
    private static void install(Context c, InputStream input) throws Exception {
        File files = c.getFilesDir(), target = dir(c);
        if (verified(target)) return;
        // The archive and extracted model coexist while installing (~262 MiB).
        if (files.getUsableSpace() < 350L * 1024 * 1024) throw new IOException("not enough free space");
        File archive = File.createTempFile("reply-model-", ".part", files);
        File stage = File.createTempFile("reply-model-stage-", ".tmp", files);
        if (!stage.delete() || !stage.mkdir()) { archive.delete(); throw new IOException("cannot stage model"); }
        try {
            try (FileOutputStream out = new FileOutputStream(archive)) {
                if (!ARCHIVE_SHA.equals(copyDigest(input, out, ARCHIVE_BYTES))) throw new IOException("archive checksum mismatch");
                out.getFD().sync();
            }
            boolean[] found = new boolean[FILES.length];
            try (TarArchiveInputStream tar = new TarArchiveInputStream(new BZip2CompressorInputStream(new FileInputStream(archive)))) {
                TarArchiveEntry entry;
                while ((entry = tar.getNextTarEntry()) != null) {
                    checkCancelled();
                    String path = entry.getName();
                    while (path.startsWith("./")) path = path.substring(2);
                    for (int i = 0; i < FILES.length; i++) {
                        Entry expected = FILES[i];
                        if (!path.equals(NAME + "/" + expected.name)) continue;
                        if (!entry.isFile() || found[i] || entry.getSize() != expected.bytes) throw new IOException("invalid archive entry");
                        try (FileOutputStream out = new FileOutputStream(new File(stage, expected.name))) {
                            if (!expected.sha.equals(copyDigest(tar, out, expected.bytes))) throw new IOException("model checksum mismatch");
                            out.getFD().sync();
                        }
                        found[i] = true;
                    }
                }
            }
            for (boolean item : found) if (!item) throw new IOException("model archive incomplete");
            checkCancelled();
            // Only this app-private model directory can be replaced, and only
            // after the new archive and every staged file have been verified.
            if (target.exists()) delete(target);
            if (!stage.renameTo(target)) throw new IOException("cannot publish model");
            percent = 100;
        } finally { archive.delete(); delete(stage); }
    }
    private static String copyDigest(InputStream in, FileOutputStream out, long expected) throws IOException {
        MessageDigest md;
        try { md = MessageDigest.getInstance("SHA-256"); } catch (Exception e) { throw new IOException(e); }
        byte[] buf = new byte[65536]; long total = 0;
        while (true) {
            checkCancelled();
            int n = in.read(buf);
            if (n < 0) break;
            if (n == 0) throw new IOException("no model data progress");
            total += n;
            if (total > expected) throw new IOException("model file too large");
            md.update(buf, 0, n);
            if (out != null) out.write(buf, 0, n);
            if (expected == ARCHIVE_BYTES) percent = (int) (total * 90 / expected);
        }
        if (total != expected) throw new IOException("incomplete model file");
        StringBuilder hex = new StringBuilder();
        for (byte b : md.digest()) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
        return hex.toString();
    }
    private static void checkCancelled() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("cancelled");
    }
    private static void delete(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File f : children) delete(f);
        file.delete();
    }
}
