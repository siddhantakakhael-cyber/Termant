#!/usr/bin/env python3
"""Fetch the pinned sherpa Android runtime and JVM support jars for the APK."""
import hashlib
import io
import os
import sys
import urllib.request
import zipfile
from pathlib import Path

out = Path(sys.argv[1])
lib = out / 'apk' / 'lib'
dest = out / 'sherpa'
dest.mkdir(parents=True, exist_ok=True)

def get(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers={'User-Agent': 'Termant-build'}), timeout=180) as r:
        return r.read()

a = get('https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar')
assert len(a) == 58117176 and hashlib.sha256(a).hexdigest() == '1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc', 'sherpa AAR checksum mismatch'
with zipfile.ZipFile(io.BytesIO(a)) as z:
    assert not z.testzip(), 'damaged sherpa AAR'
    (dest / 'sherpa.jar').write_bytes(z.read('classes.jar'))
    for abi in ('arm64-v8a', 'armeabi-v7a', 'x86_64'):
        entries = [n for n in z.namelist() if n.startswith('jni/' + abi + '/') and n.endswith('.so')]
        assert any(n.endswith('/libsherpa-onnx-jni.so') for n in entries), 'sherpa JNI missing for ' + abi
        assert any(n.endswith('/libonnxruntime.so') for n in entries), 'ONNX runtime missing for ' + abi
        (lib / abi).mkdir(parents=True, exist_ok=True)
        for n in entries:
            (lib / abi / Path(n).name).write_bytes(z.read(n))

maven = os.environ.get('TERMANT_MAVEN', 'https://repo.maven.apache.org/maven2')
for path, name in [
    ('org/jetbrains/kotlin/kotlin-stdlib/1.9.25/kotlin-stdlib-1.9.25.jar', 'kotlin.jar'),
    ('org/apache/commons/commons-compress/1.21/commons-compress-1.21.jar', 'compress.jar'),
]:
    try:
        data = get(maven + '/' + path)
    except Exception:
        if 'TERMANT_MAVEN' in os.environ:
            raise
        data = get('https://maven-central.storage-download.googleapis.com/maven2/' + path)
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        assert not z.testzip(), name + ': damaged jar'
    (dest / name).write_bytes(data)
print('sherpa runtime and dependencies ready')
