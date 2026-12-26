#!/usr/bin/env python3
"""Fetch the official pinned Kotlin command-line compiler from npm."""
import base64
import hashlib
import io
import os
from pathlib import Path
import sys
import tarfile
import urllib.request

url = 'https://registry.npmjs.org/kotlin-compiler/-/kotlin-compiler-1.9.25.tgz'
expected = '2cbw9qj0z2KAPrasYhUMEef9SiXXVaxommUdsQLXs4sDo3Gks47dJ8UFWAeqF0SMNwp+/KkxH+QVgIdxtXtHWg=='
with urllib.request.urlopen(urllib.request.Request(url, headers={'User-Agent': 'Termant-build'}), timeout=180) as response:
    archive = response.read()
if base64.b64encode(hashlib.sha512(archive).digest()).decode() != expected:
    raise RuntimeError('Kotlin compiler checksum mismatch')
dest = Path(sys.argv[1]).resolve()
dest.mkdir(parents=True, exist_ok=True)
with tarfile.open(fileobj=io.BytesIO(archive), mode='r:gz') as tar:
    for member in tar.getmembers():
        path = (dest / member.name).resolve()
        if not path.is_relative_to(dest) or member.issym() or member.islnk():
            raise RuntimeError('Unsafe Kotlin archive')
    tar.extractall(dest)
os.chmod(dest / 'package/bin/kotlinc', 0o755)
print('Pinned Kotlin compiler ready')
