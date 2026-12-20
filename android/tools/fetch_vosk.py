#!/usr/bin/env python3
"""Fetch Vosk's Android libraries for the offline ear.

    fetch_vosk.py <build out dir>

The build has no Maven, so the two artifacts the offline recognizer needs are
downloaded from Maven Central and unpacked:

    com.alphacephei:vosk-android:0.3.75   the recognizer: classes and libvosk.so
    net.java.dev.jna:jna:5.18.1           the bridge the recognizer calls through

The versions are the ones the official Vosk demo (alphacep/vosk-android-demo)
builds with. For every ABI the APK ships (arm64-v8a, armeabi-v7a, x86_64) the
native libraries land in <out>/apk/lib/<abi>/ and the classes in <out>/vosk/
for javac and d8. Nothing is trusted: each archive is checked as a zip, every
native library it promises must be there, and an empty or missing file fails
the build with the path that is wrong.
"""
import io
import os
import sys
import urllib.request
import urllib.error
import zipfile

# Maven Central; TERMANT_MAVEN points the test harness at a mirror.
MAVEN = os.environ.get("TERMANT_MAVEN", "https://repo.maven.apache.org/maven2")
# Both hosts are Maven Central; an explicit test mirror must not fall back.
MAVENS = (MAVEN,) if "TERMANT_MAVEN" in os.environ else (
    MAVEN, "https://repo1.maven.org/maven2", "https://maven-central.storage-download.googleapis.com/maven2")
ABIS = ("arm64-v8a", "armeabi-v7a", "x86_64")
# {path under Maven Central, classes jar it writes, native library it must carry}
ARTIFACTS = (
    ("com/alphacephei/vosk-android/0.3.75/vosk-android-0.3.75.aar", "vosk.jar", "libvosk.so"),
    ("net/java/dev/jna/jna/5.18.1/jna-5.18.1.aar", "jna.jar", "libjnidispatch.so"),
)


def get(url):
    req = urllib.request.Request(url, headers={"User-Agent": "termant-build"})
    with urllib.request.urlopen(req, timeout=120) as r:
        return r.read()


def unpack(data, name, jar, native, out_classes, out_libs):
    """The classes jar and the native libraries of one AAR, checked as they come out."""
    try:
        aar = zipfile.ZipFile(io.BytesIO(data))
    except zipfile.BadZipFile:
        raise SystemExit(f"{name}: not a zip (a Maven error page, perhaps)")
    broken = aar.testzip()
    if broken:
        raise SystemExit(f"{name}: damaged entry {broken}")
    if "classes.jar" not in aar.namelist():
        raise SystemExit(f"{name}: no classes.jar inside")
    with open(os.path.join(out_classes, jar), "wb") as f:
        f.write(aar.read("classes.jar"))
    found = {}
    for entry in aar.namelist():
        parts = entry.split("/")
        # AARs carry native libraries under jni/<abi>/ (the spec) or jniLibs/<abi>/
        if len(parts) == 3 and parts[0] in ("jni", "jniLibs") and parts[1] in ABIS:
            if parts[2] == native:
                found[parts[1]] = entry
    missing = [abi for abi in ABIS if abi not in found]
    if missing:
        raise SystemExit(f"{name}: no {native} for {', '.join(missing)}")
    for abi in ABIS:
        target_dir = os.path.join(out_libs, abi)
        os.makedirs(target_dir, exist_ok=True)
        with aar.open(found[abi]) as src, open(os.path.join(target_dir, native), "wb") as dst:
            while True:
                chunk = src.read(1 << 16)
                if not chunk:
                    break
                dst.write(chunk)
        size = os.path.getsize(os.path.join(target_dir, native))
        if size == 0:
            raise SystemExit(f"{name}: {abi}/{native} came out empty")
    print(f"  {jar} + {native} for {', '.join(ABIS)}")


def main(dest):
    out_classes = os.path.join(dest, "vosk")
    out_libs = os.path.join(dest, "apk", "lib")
    os.makedirs(out_classes, exist_ok=True)
    for path, jar, native in ARTIFACTS:
        data = None
        for base in MAVENS:
            url = f"{base}/{path}"
            print(f"== {url}")
            try:
                data = get(url)
                break
            except (urllib.error.URLError, TimeoutError, OSError) as e:
                if base == MAVENS[-1]:
                    raise
                print(f"  Maven endpoint failed: {e}; trying the other Central host")
        unpack(data, os.path.basename(path), jar, native, out_classes, out_libs)
    # the check build.sh makes too, but here with the paths that are wrong
    for abi in ABIS:
        for _, jar, native in ARTIFACTS:
            for what in (os.path.join(out_classes, jar), os.path.join(out_libs, abi, native)):
                if not os.path.isfile(what) or os.path.getsize(what) == 0:
                    raise SystemExit(f"missing after fetch: {what}")
    print("vosk: ready")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    main(sys.argv[1])
