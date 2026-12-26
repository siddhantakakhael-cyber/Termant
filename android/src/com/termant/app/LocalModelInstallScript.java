package com.termant.app;

/** Shell fragment used by the guest installer; kept separate so resume behavior can be tested. */
final class LocalModelInstallScript {
    private LocalModelInstallScript() { }
    private static String quote(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    static String download(String file, long bytes, String hash, String url) {
        return "w=" + quote(file) + "; expected=" + bytes + "\n"
                + "mkdir -p \"$(dirname \"$w\")\"\n"
                + "size=0; [ ! -f \"$w\" ] || size=$(wc -c < \"$w\")\n"
                + "if [ \"$size\" -gt \"$expected\" ]; then echo 'Model file is larger than expected'; exit 1; fi\n"
                + "if [ \"$size\" -lt \"$expected\" ]; then\n"
                + "  ( while :; do s=0; [ ! -f \"$w\" ] || s=$(wc -c < \"$w\"); "
                + "p=$((s * 100 / expected)); [ \"$p\" -le 100 ] || p=100; "
                + "echo TERMANT_LOCAL 3 \"$p\"; sleep 2; done ) & poll=$!\n"
                + "  if ! curl -fsSL --retry 2 -C - -o \"$w\" " + quote(url) + "; then\n"
                + "    kill \"$poll\" 2>/dev/null || true; wait \"$poll\" 2>/dev/null || true; "
                + "echo 'Model download failed; partial file kept'; exit 1\n"
                + "  fi\n"
                + "  kill \"$poll\" 2>/dev/null || true; wait \"$poll\" 2>/dev/null || true\n"
                + "fi\n"
                + "size=0; [ ! -f \"$w\" ] || size=$(wc -c < \"$w\")\n"
                + "[ \"$size\" -eq \"$expected\" ] || { echo 'Model download is incomplete'; exit 1; }\n"
                + "echo TERMANT_LOCAL 3 100\n"
                + "printf '%s  %s\\n' " + quote(hash) + " \"$w\" | sha256sum -c - "
                + "|| { echo 'Model checksum failed'; exit 1; }\n";
    }

    static long requiredBytes(long total, long present, boolean engineReady) {
        long remaining = Math.max(0, total - Math.max(0, present));
        return remaining + (engineReady ? 0 : 2L * 1024 * 1024 * 1024) + 512L * 1024 * 1024;
    }
}
