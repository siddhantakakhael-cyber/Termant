#!/usr/bin/env bash
# Test-only: fetch the same model pinned by OfflineReplyModel, never an APK asset.
set -euo pipefail
T=${1:?destination directory required}
mkdir -p "$T/model"
archive="$T/model.tar.bz2"
curl -fL --retry 2 --connect-timeout 30 --max-time 600 \
  'https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2' -o "$archive"
test "$(wc -c < "$archive")" -eq 128774318
echo "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427  $archive" | sha256sum -c -
# Extract only the exact files expected by the Android installer.
python3 - "$archive" "$T/model" <<'PY'
import pathlib, shutil, sys, tarfile
prefix = 'sherpa-onnx-supertonic-3-tts-int8-2026-05-11/'
names = {'duration_predictor.int8.onnx', 'text_encoder.int8.onnx',
         'vector_estimator.int8.onnx', 'vocoder.int8.onnx', 'tts.json',
         'unicode_indexer.bin', 'voice.bin'}
found = set()
with tarfile.open(sys.argv[1], 'r:bz2') as tar:
    for entry in tar:
        path = entry.name.removeprefix('./')
        if not path.startswith(prefix) or path[len(prefix):] not in names:
            continue
        name = path[len(prefix):]
        if not entry.isfile() or name in found or not 0 < entry.size < 250_000_000:
            raise ValueError('invalid model entry: ' + name)
        with tar.extractfile(entry) as src, open(pathlib.Path(sys.argv[2]) / name, 'wb') as dst:
            shutil.copyfileobj(src, dst)
        found.add(name)
if found != names:
    raise ValueError('missing model entries: ' + repr(names - found))
PY
