package com.termant.app;

import java.io.File;
import java.nio.file.Files;

/** Host-side migration check; it does not test speech accuracy or download connectivity. */
public final class VoskModelSpecTest {
    private static void check(boolean condition) { if (!condition) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        File files = Files.createTempDirectory("vosk-model-test").toFile();
        File old = new File(files, "vosk-hi/am/final.mdl");
        File current = new File(VoskModelSpec.dir(files), "am/final.mdl");
        try {
            check(old.getParentFile().mkdirs());
            check(old.createNewFile());
            check(!VoskModelSpec.installed(files));
            check(current.getParentFile().mkdirs());
            check(!VoskModelSpec.installed(files));
            check(current.createNewFile());
            check(VoskModelSpec.installed(files));
            check(VoskModelSpec.URL.endsWith("vosk-model-small-en-in-0.4.zip"));
            check(VoskModelSpec.ZIP_BYTES == 37_573_330L);
        } finally {
            current.delete(); current.getParentFile().delete(); VoskModelSpec.dir(files).delete();
            old.delete(); old.getParentFile().delete(); new File(files, "vosk-hi").delete(); files.delete();
        }
        System.out.println("Vosk English model migration checks passed");
    }
}
