package com.termant.app;

import java.io.File;

/** The English (Indian) model is distinct from previously installed Hindi models. */
final class VoskModelSpec {
    static final String URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip";
    static final String SHA256 = "20663dcac4d5cb783a579c54d98339344a688e4ec6e1b4a4b059fd1235454cc7";
    static final long ZIP_BYTES = 37_573_330L;
    static final String DIR = "vosk-en-in-0.4";

    private VoskModelSpec() { }

    static File dir(File files) { return new File(files, DIR); }
    static boolean installed(File files) {
        return new File(new File(dir(files), "am"), "final.mdl").isFile();
    }
}
