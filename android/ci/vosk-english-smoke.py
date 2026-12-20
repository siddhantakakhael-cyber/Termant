#!/usr/bin/env python3
"""Check the official English model and decode Vosk's sample, not a real mic test."""
import hashlib
import json
from pathlib import Path
import sys
import tempfile
import wave
import zipfile

from vosk import KaldiRecognizer, Model, SetLogLevel

archive, sample = map(Path, sys.argv[1:])
expected = '20663dcac4d5cb783a579c54d98339344a688e4ec6e1b4a4b059fd1235454cc7'
assert archive.stat().st_size == 37_573_330
with archive.open('rb') as data:
    assert hashlib.file_digest(data, 'sha256').hexdigest() == expected
SetLogLevel(-1)
with tempfile.TemporaryDirectory() as folder:
    with zipfile.ZipFile(archive) as source:
        # Extract only after verifying the archive against the pinned digest.
        source.extractall(folder)
    model = Model(str(Path(folder) / 'vosk-model-small-en-in-0.4'))
    with wave.open(str(sample), 'rb') as wav:
        assert wav.getnchannels() == 1 and wav.getsampwidth() == 2 and wav.getframerate() == 16000
        recognizer = KaldiRecognizer(model, 16000)
        words = []
        while chunk := wav.readframes(4000):
            if recognizer.AcceptWaveform(chunk):
                words.append(json.loads(recognizer.Result()).get('text', ''))
        words.append(json.loads(recognizer.FinalResult()).get('text', ''))
        result = ' '.join(words).strip()
        assert result, 'Vosk did not recognise any words in the sample'
        print('English model sample transcript:', result)
