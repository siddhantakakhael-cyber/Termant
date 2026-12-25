package com.termant.app;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;

/** Local synthetic bytes only; does not download or run the actual model. */
public final class IndicScreenModelTest {
    static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    static String sha(byte[] data) throws Exception {
        StringBuilder out = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(data)) out.append(String.format("%02x", b & 255));
        return out.toString();
    }
    static void noStage(File root) {
        File[] files = root.listFiles((dir, name) -> name.startsWith("screen-indic-stage-"));
        check(files != null && files.length == 0, "staging files retained");
    }
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("indic-model-test-").toFile();
        byte[] a = "mock model".getBytes(StandardCharsets.UTF_8), b = "mock tokens".getBytes(StandardCharsets.UTF_8);
        IndicScreenModel.Entry[] entries = {
            new IndicScreenModel.Entry("model.int8.onnx", "model", a.length, sha(a)),
            new IndicScreenModel.Entry("tokens.txt", "tokens", b.length, sha(b))
        };
        try {
            IndicScreenModel.Source valid = url -> new ByteArrayInputStream(url.equals("model") ? a : b);
            check(!IndicScreenModel.verified(IndicScreenModel.directory(root), entries), "uninstalled reported ready");
            try {
                IndicScreenModel.install(root, entries, url -> new ByteArrayInputStream(url.equals("model") ? a : new byte[b.length]));
                throw new AssertionError("wrong checksum accepted");
            } catch (IOException expected) { }
            noStage(root);
            check(!IndicScreenModel.directory(root).exists(), "bad file published");
            try {
                IndicScreenModel.install(root, entries, url -> new ByteArrayInputStream(new byte[99]));
                throw new AssertionError("oversized file accepted");
            } catch (IOException expected) { }
            noStage(root);
            try {
                IndicScreenModel.install(root, entries, url -> new ByteArrayInputStream(new byte[1]));
                throw new AssertionError("truncated file accepted");
            } catch (IOException expected) { }
            noStage(root);
            try {
                IndicScreenModel.install(root, entries, url -> {
                    if (url.equals("tokens")) throw new IOException("network failed");
                    return new ByteArrayInputStream(a);
                });
                throw new AssertionError("partial install accepted");
            } catch (IOException expected) { }
            noStage(root);
            Thread.currentThread().interrupt();
            try { IndicScreenModel.install(root, entries, valid); throw new AssertionError("interrupted download accepted"); }
            catch (java.io.InterruptedIOException expected) { }
            finally { Thread.interrupted(); }
            noStage(root);
            final long[] progress = {0};
            IndicScreenModel.install(root, entries, valid, (done, total) -> {
                check(total == a.length + b.length && done >= progress[0] && done <= total, "invalid download progress");
                progress[0] = done;
            });
            check(progress[0] == a.length + b.length, "download progress incomplete");
            File dest = IndicScreenModel.directory(root);
            check(IndicScreenModel.verified(dest, entries), "correct install not verified");
            IndicScreenModel.install(root, entries, url -> { throw new AssertionError("redownloaded verified install"); });
            Files.write(new File(dest, "tokens.txt").toPath(), new byte[b.length]);
            check(!IndicScreenModel.verified(dest, entries), "corruption went unnoticed");
            try { IndicScreenModel.install(root, entries, valid); throw new AssertionError("corrupt install replaced"); }
            catch (IOException expected) { }
            check(new File(dest, "tokens.txt").isFile(), "existing model files were deleted");
            noStage(root);
            try { new IndicScreenModel.Entry("../other", "x", 1, sha(a)); throw new AssertionError("unsafe path accepted"); }
            catch (IllegalArgumentException expected) { }
            System.out.println("PASS Hindi model verified staging (synthetic bytes only)");
        } finally {
            File dest = IndicScreenModel.directory(root);
            new File(dest, "model.int8.onnx").delete(); new File(dest, "tokens.txt").delete();
            dest.delete(); root.delete();
        }
    }
}
