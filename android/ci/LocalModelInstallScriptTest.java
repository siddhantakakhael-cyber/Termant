package com.termant.app;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;

/** Real bash and fake curl: validate resume, hash failure, incomplete download and space accounting. */
public final class LocalModelInstallScriptTest {
    private static void check(boolean value, String detail) { if (!value) throw new AssertionError(detail); }
    private static String digest(byte[] b) throws Exception {
        StringBuilder s = new StringBuilder();
        for (byte v : MessageDigest.getInstance("SHA-256").digest(b)) s.append(String.format("%02x", v & 255));
        return s.toString();
    }
    private static int run(Path dir, Path file, byte[] data, boolean shortResponse) throws Exception {
        String script = "set -e\n" + LocalModelInstallScript.download(file.toString(), data.length, digest(data), "https://invalid.test/model");
        ProcessBuilder pb = new ProcessBuilder("/bin/bash", "-c", script);
        pb.redirectErrorStream(true);
        pb.environment().put("PATH", dir.toString() + ":" + System.getenv("PATH"));
        pb.environment().put("FAKE_SOURCE", dir.resolve("source").toString());
        pb.environment().put("FAKE_LOG", dir.resolve("curl.log").toString());
        pb.environment().put("FAKE_SHORT", shortResponse ? "1" : "0");
        Process p = pb.start();
        if (!p.waitFor(10, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new AssertionError("installer hung"); }
        return p.exitValue();
    }
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("local-model-test");
        Path fake = dir.resolve("curl"), file = dir.resolve("weights.gguf"), log = dir.resolve("curl.log");
        byte[] data = "downloaded-model".getBytes(StandardCharsets.UTF_8);
        Files.write(dir.resolve("source"), data);
        Files.write(fake, ("#!/bin/bash\nset -e\necho called >> \"$FAKE_LOG\"\n"
                + "while [ $# -gt 0 ]; do if [ \"$1\" = -o ]; then out=$2; shift 2; else shift; fi; done\n"
                + "if [ \"$FAKE_SHORT\" = 1 ]; then printf tiny > \"$out\"; else cp \"$FAKE_SOURCE\" \"$out\"; fi\n").getBytes(StandardCharsets.UTF_8));
        check(fake.toFile().setExecutable(true), "fake curl executable");
        Files.write(file, data);
        check(run(dir, file, data, false) == 0, "completed download should verify");
        check(!Files.exists(log), "completed download must not be fetched again");
        Files.write(file, "partial".getBytes(StandardCharsets.UTF_8));
        check(run(dir, file, data, false) == 0, "partial download should resume");
        check(Files.exists(log) && java.util.Arrays.equals(Files.readAllBytes(file), data), "resume file");
        Files.delete(log);
        byte[] corrupt = data.clone(); corrupt[0] ^= 1; Files.write(file, corrupt);
        check(run(dir, file, data, false) != 0, "bad hash must fail");
        check(!Files.exists(log) && java.util.Arrays.equals(Files.readAllBytes(file), corrupt), "corrupt file kept for explicit repair");
        Files.write(file, new byte[0]);
        check(run(dir, file, data, true) != 0, "short download must fail without hanging");
        long base = 512L * 1024 * 1024;
        check(LocalModelInstallScript.requiredBytes(100, 100, true) == base, "complete model requires only margin");
        check(LocalModelInstallScript.requiredBytes(100, 20, true) == base + 80, "remaining download budget");
        check(LocalModelInstallScript.requiredBytes(100, 100, false) == base + 2L * 1024 * 1024 * 1024, "engine budget");
        System.out.println("local model installer resume and storage tests PASS");
    }
}
