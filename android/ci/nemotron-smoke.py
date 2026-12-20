#!/usr/bin/env python3
"""Host-only real-model smoke test of official recorded sample, never a mic test."""
import hashlib
from contextlib import nullcontext
from pathlib import Path
import sys
import tarfile
import tempfile
import wave

import numpy as np
import sherpa_onnx

archive = Path(sys.argv[1])
sample = Path(sys.argv[2])
assert archive.stat().st_size == 475_271_763
with archive.open('rb') as f:
    assert hashlib.file_digest(f, 'sha256').hexdigest() == 'c6bf5e0df765f9d5b43bc9e0536d4b4b3e7d40bdf5ecf13e45f134c51c05ae3a'
root = 'sherpa-onnx-nemotron-3.5-asr-streaming-0.6b-560ms-int8-2026-06-11'
required = ['encoder.int8.onnx', 'decoder.int8.onnx', 'joiner.int8.onnx', 'tokens.txt']
staging = sys.argv[3] if len(sys.argv) > 3 else None
if staging:
    Path(staging).mkdir(parents=True, exist_ok=True)
with (nullcontext(staging) if staging else tempfile.TemporaryDirectory()) as tmp:
    with tarfile.open(archive, 'r:bz2') as source:
        members = {m.name.removeprefix('./'): m for m in source if m.isfile()}
        for path in required:
            member = members[root + '/' + path]
            dest = Path(tmp, path)
            dest.parent.mkdir(parents=True, exist_ok=True)
            with source.extractfile(member) as f, dest.open('wb') as output:
                import shutil
                shutil.copyfileobj(f, output)
    r = sherpa_onnx.OnlineRecognizer.from_transducer(
        tokens=str(Path(tmp, 'tokens.txt')), encoder=str(Path(tmp, 'encoder.int8.onnx')),
        decoder=str(Path(tmp, 'decoder.int8.onnx')), joiner=str(Path(tmp, 'joiner.int8.onnx')),
        model_type='nemo_transducer', num_threads=2, enable_endpoint_detection=True)
    stream = r.create_stream()
    stream.set_option('language', 'auto')
    with wave.open(str(sample), 'rb') as wav:
        assert wav.getframerate() == 16000 and wav.getnchannels() == 1 and wav.getsampwidth() == 2
        while data := wav.readframes(1600):
            stream.accept_waveform(16000, np.frombuffer(data, dtype='<i2').astype(np.float32) / 32768)
            while r.is_ready(stream): r.decode_stream(stream)
        stream.input_finished()
        while r.is_ready(stream): r.decode_stream(stream)
    result = r.get_result(stream).strip()
    assert result, 'model returned an empty transcript'
    print('nemotron-smoke=PASS (Vosk recorded English sample, host runtime only)')
    print('transcript:', result)
