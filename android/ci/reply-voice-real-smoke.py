#!/usr/bin/env python3
"""Experimental Supertonic 3 ARM-host smoke test, not app integration or a quality rating.

The caller downloads and checks the upstream model archive before extraction.
Only fixed, non-user test sentences are generated; nothing is sent to a voice API.
"""
import math
import os
from pathlib import Path
import struct
import time
import wave

import sherpa_onnx

root = Path(os.environ['VOICE_MODEL_DIR'])
out = Path(os.environ['VOICE_OUTPUT_DIR'])
out.mkdir(parents=True, exist_ok=True)
config = sherpa_onnx.OfflineTtsConfig(
    model=sherpa_onnx.OfflineTtsModelConfig(
        supertonic=sherpa_onnx.OfflineTtsSupertonicModelConfig(
            duration_predictor=str(root / 'duration_predictor.int8.onnx'),
            text_encoder=str(root / 'text_encoder.int8.onnx'),
            vector_estimator=str(root / 'vector_estimator.int8.onnx'),
            vocoder=str(root / 'vocoder.int8.onnx'),
            tts_json=str(root / 'tts.json'),
            unicode_indexer=str(root / 'unicode_indexer.bin'),
            voice_style=str(root / 'voice.bin'),
        ), num_threads=2, provider='cpu', debug=False,
    ),
)
start = time.monotonic()
tts = sherpa_onnx.OfflineTts(config)
print('model load: %.2fs; speakers: %d' % (time.monotonic() - start, tts.num_speakers), flush=True)
# This only tests that audio is generated, not whether words were read correctly.
for name, language, text in (
    ('hindi', 'hi', 'नमस्ते, मैं आपके सवाल का जवाब दे रही हूँ। आज आपका दिन कैसा है?'),
    ('mixed-script', 'hi', 'आपका WhatsApp message तैयार है, please एक बार check कर लें।'),
    ('english', 'en', 'Hello, I am ready to help. What would you like to do today?'),
):
    generation = sherpa_onnx.GenerationConfig()
    generation.sid = 0
    generation.speed = 1.0
    generation.num_steps = 5
    # pybind returns a copy of extra; assign the complete dictionary.
    generation.extra = {'lang': language}
    start = time.monotonic()
    audio = tts.generate(text, generation)
    elapsed = time.monotonic() - start
    samples = audio.samples
    if not 8000 <= audio.sample_rate <= 48000 or len(samples) < audio.sample_rate // 4:
        raise RuntimeError(name + ': invalid or empty audio')
    if not all(math.isfinite(s) for s in samples):
        raise RuntimeError(name + ': nonfinite audio')
    peak = max(abs(s) for s in samples)
    if peak < 0.001:
        raise RuntimeError(name + ': effectively silent audio')
    path = out / (name + '.wav')
    with wave.open(str(path), 'wb') as wav:
        wav.setnchannels(1)
        wav.setsampwidth(2)
        wav.setframerate(audio.sample_rate)
        wav.writeframes(b''.join(struct.pack('<h', int(max(-1, min(1, s)) * 32767)) for s in samples))
    duration = len(samples) / audio.sample_rate
    print('%s: %.2fs generation, %.2fs audio, RTF %.2f, peak %.3f' %
          (name, elapsed, duration, elapsed / duration, peak), flush=True)
print('PASS: synthetic audio generated; pronunciation, naturalness and real-phone performance are untested', flush=True)
