#!/usr/bin/env python3
"""Real pinned Hindi CTC model on a public recorded WAV, host only.

No microphone, screen action, network service for inference, or phone test.
The model and sample must already be downloaded to a temporary directory.
"""
import hashlib
import sys
import time
import wave
from pathlib import Path

import numpy as np
import sherpa_onnx

folder = Path(sys.argv[1])
model = folder / "model.int8.onnx"
tokens = folder / "tokens.txt"
wav = folder / "sample.wav"
pcm = folder / "sample.pcm"


def verify(path, size, expected):
    assert path.stat().st_size == size, f"unexpected size for {path.name}"
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    assert h.hexdigest() == expected, f"checksum mismatch for {path.name}"


verify(model, 197595593, "915c71e04dd7e5378a4057fdebb252b3a587188e4e99db6d7ce0909ad5ad05fa")
verify(tokens, 67605, "ee60967630213f31951817ac8b402b92ec18cce80718a24a49b388e56672dfb2")
raw = wav.read_bytes()
assert len(raw) == 183110
assert hashlib.sha1(b"blob " + str(len(raw)).encode() + b"\0" + raw).hexdigest() == "b582f5ceb51a136800a726f35d158fc3ca0d36e9"
with wave.open(str(wav), "rb") as w:
    assert w.getsampwidth() == 2 and 1 <= w.getnchannels() <= 2
    rate, channels = w.getframerate(), w.getnchannels()
    samples = np.frombuffer(w.readframes(w.getnframes()), dtype="<i2").astype(np.float32)
    if channels > 1:
        samples = samples.reshape(-1, channels).mean(axis=1)
    assert rate > 0 and len(samples) > rate
    if rate != 16000:
        length = int(len(samples) * 16000 / rate)
        samples = np.interp(np.arange(length) * rate / 16000, np.arange(len(samples)), samples).astype(np.float32)
    assert np.max(np.abs(samples)) > 100
    samples = np.clip(samples, -32768, 32767)
    pcm.write_bytes(samples.astype("<i2").tobytes())
    samples = samples / 32768.0

start = time.monotonic()
recognizer = sherpa_onnx.OfflineRecognizer.from_nemo_ctc(
    model=str(model), tokens=str(tokens), num_threads=2, decoding_method="greedy_search"
)
stream = recognizer.create_stream()
stream.accept_waveform(16000, samples)
recognizer.decode_stream(stream)
text = stream.result.text.strip()
assert len(text) > 2 and any("\u0900" <= c <= "\u097f" for c in text), f"no Hindi text: {text!r}"
print(f"indic-host-smoke=PASS (public recorded Hindi WAV; {len(samples)/16000:.1f}s audio; {time.monotonic()-start:.1f}s load and decode)")
print("Recognized:", text)
