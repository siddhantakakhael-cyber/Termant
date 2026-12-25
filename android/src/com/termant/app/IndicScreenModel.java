package com.termant.app;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * Pinned Hindi IndicConformer CTC files for the future screen-only recognizer.
 * Installing is explicit and separate from all existing voice models. The caller
 * must run this on a worker thread and obtain consent before using the network.
 */
final class IndicScreenModel {
    private static final String REVISION = "9721eb71eea141fae0982cfcdb9dd2e3d4953c4a";
    private static final String BASE = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/" + REVISION + "/";
    static final Entry[] FILES = {
        new Entry("model.int8.onnx", BASE + "hi/model.int8.onnx", 197595593L,
                "915c71e04dd7e5378a4057fdebb252b3a587188e4e99db6d7ce0909ad5ad05fa"),
        new Entry("tokens.txt", BASE + "tokens.txt", 67605L,
                "ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2")
    };
    interface Source { InputStream open(String url) throws IOException; }
    interface Progress { void onProgress(long bytes, long total); }
    static final class Entry {
        final String name, url, sha256;
        final long bytes;
        Entry(String name, String url, long bytes, String sha256) {
            if (name == null || !name.matches("[A-Za-z0-9._-]+") || name.equals(".") || name.equals("..")
                    || bytes <= 0 || sha256 == null || !sha256.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("invalid model entry");
            this.name = name; this.url = url; this.bytes = bytes; this.sha256 = sha256;
        }
    }
    private IndicScreenModel() { }

    static File directory(File files) { return new File(files, "screen-indicconformer-hi-v1"); }

    /** Verify installed files before loading; no trust in a marker or file size alone. */
    static boolean verified(File dir, Entry[] entries) throws IOException {
        if (!dir.isDirectory()) return false;
        for (Entry e : entries) {
            File file = new File(dir, e.name);
            if (!file.isFile() || file.length() != e.bytes) return false;
            try (InputStream in = new FileInputStream(file)) {
                if (!digest(in, e.bytes, null).equals(e.sha256)) return false;
            }
        }
        return true;
    }

    static void install(File files, Progress progress) throws IOException {
        install(files, FILES, IndicScreenModel::openHttps, progress);
    }

    static void install(File files, Entry[] entries, Source source) throws IOException {
        install(files, entries, source, null);
    }

    /** Stage and verify both files before publishing. Never replace an existing directory. */
    static synchronized void install(File files, Entry[] entries, Source source, Progress progress) throws IOException {
        if (!files.isDirectory()) throw new IOException("app files directory unavailable");
        File dest = directory(files);
        if (dest.exists()) {
            if (verified(dest, entries)) return;
            throw new IOException("existing Hindi model is incomplete or corrupt; not replacing it");
        }
        long needed = 16L * 1024 * 1024; // allow space beyond the model files
        for (Entry e : entries) {
            if (Long.MAX_VALUE - needed < e.bytes) throw new IOException("invalid model size");
            needed += e.bytes;
        }
        if (files.getUsableSpace() < needed) throw new IOException("not enough free space for Hindi model");
        File stage = File.createTempFile("screen-indic-stage-", ".tmp", files);
        if (!stage.delete() || !stage.mkdir()) throw new IOException("cannot create model staging directory");
        try {
            final long total = needed - 16L * 1024 * 1024;
            long completed = 0;
            for (Entry e : entries) {
                File target = new File(stage, e.name);
                InputStream sourceStream = source.open(e.url);
                final long base = completed;
                try (InputStream in = progress == null ? sourceStream : new java.io.FilterInputStream(sourceStream) {
                    private long count;
                    @Override public int read(byte[] b, int off, int len) throws IOException {
                        int n = super.read(b, off, len);
                        if (n > 0) { count += n; progress.onProgress(base + count, total); }
                        return n;
                    }
                }; FileOutputStream out = new FileOutputStream(target)) {
                    if (!digest(in, e.bytes, out).equals(e.sha256)) throw new IOException("model checksum mismatch: " + e.name);
                    out.getFD().sync();
                }
                completed += e.bytes;
            }
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("model download cancelled");
            if (dest.exists() || !stage.renameTo(dest)) throw new IOException("could not install Hindi model; existing data kept");
        } finally {
            // Only remove files we created inside our private staging directory.
            for (Entry e : entries) new File(stage, e.name).delete();
            stage.delete();
        }
    }

    private static String digest(InputStream in, long expected, FileOutputStream out) throws IOException {
        MessageDigest sha;
        try { sha = MessageDigest.getInstance("SHA-256"); }
        catch (Exception e) { throw new IOException("SHA-256 unavailable", e); }
        byte[] buffer = new byte[32768];
        long total = 0;
        int count;
        while (true) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("model download cancelled");
            count = in.read(buffer);
            if (count == -1) break;
            if (count == 0) throw new IOException("model download made no progress");
            total += count;
            if (total > expected) throw new IOException("model file exceeds expected size");
            sha.update(buffer, 0, count);
            if (out != null) out.write(buffer, 0, count);
        }
        if (total != expected) throw new IOException("model file is incomplete");
        StringBuilder hex = new StringBuilder(64);
        for (byte b : sha.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return hex.toString();
    }

    private static InputStream openHttps(String address) throws IOException {
        URL url = new URL(address);
        for (int i = 0; i < 6; i++) {
            if (!"https".equalsIgnoreCase(url.getProtocol())) throw new IOException("model redirect is not HTTPS");
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15000); conn.setReadTimeout(30000);
            conn.setRequestProperty("Accept-Encoding", "identity");
            int code;
            try { code = conn.getResponseCode(); }
            catch (IOException e) { conn.disconnect(); throw e; }
            if (code >= 300 && code < 400) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null || location.isEmpty()) throw new IOException("model redirect missing location");
                url = new URL(url, location);
                continue;
            }
            if (code != 200) { conn.disconnect(); throw new IOException("model download HTTP " + code); }
            final InputStream body;
            try { body = conn.getInputStream(); }
            catch (IOException e) { conn.disconnect(); throw e; }
            return new java.io.FilterInputStream(body) {
                @Override public void close() throws IOException {
                    try { super.close(); } finally { conn.disconnect(); }
                }
            };
        }
        throw new IOException("too many model redirects");
    }
}
