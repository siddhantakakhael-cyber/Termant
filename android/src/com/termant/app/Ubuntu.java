package com.termant.app;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Environment;
import android.system.Os;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Where the Ubuntu system lives and how to start programs inside it with PRoot. */
final class Ubuntu {
    static final String RELEASE = "24.04";

    private Ubuntu() {
    }

    static File rootfs(Context c) {
        return new File(c.getFilesDir(), "rootfs");
    }

    /** Written last, so a half-finished install is never mistaken for a working one. */
    static File marker(Context c) {
        return new File(c.getFilesDir(), "installed");
    }

    static boolean isInstalled(Context c) {
        return marker(c).isFile();
    }

    static File fakeProc(Context c) {
        return new File(c.getFilesDir(), "proc");
    }

    private static File nativeDir(Context c) {
        return new File(c.getApplicationInfo().nativeLibraryDir);
    }

    static File proot(Context c) {
        return new File(nativeDir(c), "libproot.so");
    }

    /**
     * Ubuntu architecture matching the native libraries Android installed for
     * this app (the directory is named arm64, arm or x86_64), or null.
     */
    static String arch(Context c) {
        String abi = nativeDir(c).getName();
        if (abi.equals("arm64")) return "arm64";
        if (abi.equals("arm")) return "armhf";
        if (abi.equals("x86_64")) return "amd64";
        return null;
    }

    static String abiName(Context c) {
        return nativeDir(c).getName();
    }

    /**
     * PRoot needs libtalloc.so.2, but Android only installs libraries named
     * lib*.so. A link with the expected name is kept in app data and refreshed
     * on every start, because the install path changes when the app updates.
     */
    static void prepareHost(Context c) throws Exception {
        File lib = new File(c.getFilesDir(), "lib");
        lib.mkdirs();
        tmpDir(c).mkdirs();
        File link = new File(lib, "libtalloc.so.2");
        String target = new File(nativeDir(c), "libtalloc.so").getPath();
        try {
            if (target.equals(Os.readlink(link.getPath()))) return;
        } catch (Exception e) {
            // missing or not a link
        }
        link.delete();
        Os.symlink(target, link.getPath());
    }

    /** PRoot's own scratch: on the cache, where the file system is quickest to throw away. */
    static File tmpDir(Context c) {
        return new File(c.getCacheDir(), "proot-tmp");
    }

    /** Environment of the PRoot process itself (not of the programs inside Ubuntu). */
    static String[] hostEnvironment(Context c) {
        List<String> env = new ArrayList<>();
        File dir = nativeDir(c);
        env.add("PROOT_LOADER=" + new File(dir, "libproot-loader.so").getPath());
        File loader32 = new File(dir, "libproot-loader32.so");
        if (loader32.exists()) env.add("PROOT_LOADER_32=" + loader32.getPath());
        env.add("PROOT_TMP_DIR=" + tmpDir(c).getPath());
        env.add("LD_LIBRARY_PATH=" + new File(c.getFilesDir(), "lib").getPath() + ":" + dir.getPath());
        env.add("HOME=" + c.getFilesDir().getPath());
        env.add("PATH=/system/bin");
        return env.toArray(new String[0]);
    }

    static boolean hasStorageAccess(Context c) {
        return c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private static boolean readable(String path) {
        try (FileInputStream in = new FileInputStream(path)) {
            return in.read() >= 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** Full argv (argv[0] included) that runs {@code guest} as root inside Ubuntu. */
    static String[] command(Context c, String... guest) {
        return command(c, null, guest);
    }

    /**
     * As command, with more variables for the guest. The guest's environment starts clean
     * (env -i, further down): only what is named here or in that list reaches it, so a run's
     * own variables must be passed in guestEnv, NAME=value form.
     */
    static String[] command(Context c, String[] guestEnv, String... guest) {
        String root = rootfs(c).getPath();
        List<String> a = new ArrayList<>();
        a.add(proot(c).getPath());
        a.add("--kill-on-exit");
        a.add("--link2symlink"); // Android forbids hard links; dpkg needs them
        a.add("--sysvipc");
        a.add("-L");
        a.add("--kernel-release=6.8.0-termant");
        a.add("--root-id");
        a.add("--rootfs=" + root);
        a.add("--cwd=/root");
        a.add("--bind=/dev");
        a.add("--bind=/dev/urandom:/dev/random");
        a.add("--bind=/proc");
        a.add("--bind=/proc/self/fd:/dev/fd");
        a.add("--bind=/proc/self/fd/0:/dev/stdin");
        a.add("--bind=/proc/self/fd/1:/dev/stdout");
        a.add("--bind=/proc/self/fd/2:/dev/stderr");
        a.add("--bind=/sys");
        a.add("--bind=" + root + "/tmp:/dev/shm");

        // Android hides some /proc files from apps; tools like uptime and top
        // need them to exist, so harmless stand-ins are shown instead.
        File fake = fakeProc(c);
        for (String name : new String[]{"loadavg", "stat", "uptime", "version", "vmstat"}) {
            File f = new File(fake, name);
            if (f.isFile() && !readable("/proc/" + name)) {
                a.add("--bind=" + f.getPath() + ":/proc/" + name);
            }
        }

        if (hasStorageAccess(c)) {
            File sd = Environment.getExternalStorageDirectory();
            if (sd != null && sd.isDirectory()) {
                a.add("--bind=" + sd.getPath() + ":/sdcard");
                a.add("--bind=/storage");
            }
        }

        a.add("/usr/bin/env");
        a.add("-i");
        a.add("HOME=/root");
        a.add("USER=root");
        a.add("LOGNAME=root");
        a.add("SHELL=/bin/bash");
        a.add("TERM=xterm-256color");
        a.add("COLORTERM=truecolor");
        a.add("LANG=C.UTF-8");
        a.add("TMPDIR=/tmp");
        a.add("PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
        if (guestEnv != null) Collections.addAll(a, guestEnv);
        Collections.addAll(a, guest);
        return a.toArray(new String[0]);
    }

    static String[] shellCommand(Context c) {
        return command(c, "/bin/bash", "-l");
    }

    /** Starts the AI agent; when it closes (or cannot start) the tab becomes a normal shell. */
    static String[] agentCommand(Context c) {
        return command(c, "/bin/bash", "-l", "-c", "termant-agent; exec /bin/bash -l");
    }

    /** Files Termant adds to Ubuntu: {asset under guest/, path in Ubuntu, executable}. */
    private static final String[][] GUEST_FILES = {
            {"profile.sh", "etc/profile.d/termant.sh", ""},
            {"phone", "usr/local/bin/phone", "x"},
            {"termant-agent", "usr/local/bin/termant-agent", "x"},
            {"learn", "usr/local/bin/learn", "x"},
            {"team", "usr/local/bin/team", "x"},
            // one file, several commands: it looks at the name it was called by (see guest/kit)
            {"kit", "usr/local/bin/termant-kit", "x"},
            {"kit", "usr/local/bin/safe", "x"},
            {"kit", "usr/local/bin/tidy", "x"},
            {"kit", "usr/local/bin/study", "x"},
            {"kit", "usr/local/bin/readfile", "x"},
            {"kit", "usr/local/bin/me", "x"},
            {"kit", "usr/local/bin/watch", "x"},
            {"kit", "usr/local/bin/diary", "x"},
            {"kit", "usr/local/bin/draw", "x"},
            {"kit", "usr/local/bin/smol", "x"},
            {"kit", "usr/local/bin/apilayer", "x"},
            {"termant-web", "usr/local/bin/termant-web", "x"},
            {"termant-server", "usr/local/bin/termant-server", "x"},
            // the voice call: the server and the page it serves (single source: gvoice/ at the
            // repository root, copied over at build time)
            {"gvoice/server.py", "usr/local/lib/termant/gvoice/server.py", ""},
            {"gvoice/index.html", "usr/local/lib/termant/gvoice/index.html", ""},
            {"gvoice/build-memory.py", "usr/local/lib/termant/gvoice/build-memory.py", ""},
            {"gvoice/memory.txt", "usr/local/lib/termant/gvoice/memory.txt", ""},
            {"server.sh", "usr/local/lib/termant/server.sh", ""},
            {"AGENTS.md", "usr/local/lib/termant/AGENTS.md", ""},
            {"opencode.jsonc", "usr/local/lib/termant/opencode.jsonc", ""},
            {"github.sh", "usr/local/lib/termant/github.sh", ""},
            {"git-credential", "usr/local/lib/termant/git-credential", "x"},
    };

    /** The mark that says which version of the app has already put the files in place. */
    private static File refreshedMark(Context c) {
        return new File(c.getFilesDir(), "guest-refreshed");
    }

    /**
     * Copies Termant's helper files into Ubuntu. The mark includes the package's
     * update time as well as its version: preview APKs can share a versionCode.
     * Managed helpers are copied again after any APK update, without touching user data.
     */
    static void refreshFiles(Context c) throws IOException {
        if (!needsRefresh(c)) return;
        copyGuestFiles(c);
        markRefreshed(c);
    }

    /** The repair row: the files go in again whatever the mark says. */
    static void forceRefreshFiles(Context c) throws IOException {
        copyGuestFiles(c);
        markRefreshed(c);
    }

    private static boolean needsRefresh(Context c) {
        File mark = refreshedMark(c);
        if (!mark.isFile()) return true;
        try {
            java.io.BufferedReader in = new java.io.BufferedReader(new java.io.FileReader(mark.getPath()));
            try {
                String line = in.readLine();
                if (line == null) return true;
                return !line.equals(guestRefreshStamp(c));
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return true; // the mark is unreadable: the copy is the safe way
        }
    }

    private static String guestRefreshStamp(Context c) throws android.content.pm.PackageManager.NameNotFoundException {
        android.content.pm.PackageInfo info = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
        return "guest " + info.versionCode + " " + info.lastUpdateTime;
    }

    private static void markRefreshed(Context c) {
        try {
            Installer.write(refreshedMark(c), guestRefreshStamp(c) + "\n");
        } catch (Exception e) {
            // without the mark the files are copied again next start: the slow, safe way
        }
    }

    private static void copyGuestFiles(Context c) throws IOException {
        File root = rootfs(c);
        byte[] buf = new byte[8192];
        for (String[] entry : GUEST_FILES) {
            StringBuilder text = new StringBuilder();
            try (InputStream in = c.getAssets().open("guest/" + entry[0])) {
                int n;
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                text.append(new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
            }
            File target = new File(root, entry[1]);
            Installer.write(target, text.toString());
            try {
                Os.chmod(target.getPath(), entry[2].isEmpty() ? 0644 : 0755);
            } catch (Exception e) {
                throw new IOException("chmod " + target + ": " + e.getMessage());
            }
        }
    }

    /**
     * The one-tap cleaner: the packages apt keeps on its shelf, the shelf's index,
     * the scratch of finished jobs, and PRoot's own workroom go away; the space
     * comes back. Returns what came back, in kilobytes.
     */
    static long cleanUbuntu(Context c) throws Exception {
        long hostKb = 0;
        File scratch = tmpDir(c);
        if (scratch.isDirectory()) {
            hostKb = sizeKb(scratch);
            deleteAll(scratch);
            scratch.mkdirs();
        }
        String script = "b=$(df -k / | awk 'NR==2{print $4}')\n"
                + "apt-get clean >/dev/null 2>&1\n"
                + "rm -rf /var/lib/apt/lists/* /var/cache/apt/archives/*.deb 2>/dev/null\n"
                + "find /tmp -mindepth 1 -maxdepth 1 -exec rm -rf {} + 2>/dev/null\n"
                + "f=$(df -k / | awk 'NR==2{print $4}')\n"
                + "echo FREED_KB=$((f-b))";
        ProcessBuilder pb = new ProcessBuilder(command(c, "/bin/bash", "-c", script));
        Map<String, String> env = pb.environment();
        env.clear();
        for (String e : hostEnvironment(c)) {
            int i = e.indexOf('=');
            env.put(e.substring(0, i), e.substring(i + 1));
        }
        pb.redirectErrorStream(true);
        Process p = pb.start();
        p.getOutputStream().close();
        long freedKb = -1;
        BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
        String line;
        while ((line = in.readLine()) != null) {
            if (line.startsWith("FREED_KB=")) {
                try {
                    freedKb = Long.parseLong(line.substring(9).trim());
                } catch (NumberFormatException e) {
                    freedKb = 0;
                }
            }
        }
        if (p.waitFor() != 0) freedKb = 0; // the shelf may have been empty already
        return hostKb + Math.max(0, freedKb);
    }

    private static long sizeKb(File f) {
        if (f == null) return 0;
        if (f.isFile()) return (f.length() + 1023) / 1024;
        long sum = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) sum += sizeKb(k);
        return sum;
    }

    private static void deleteAll(File f) {
        if (f == null) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteAll(k);
        f.delete();
    }
}
