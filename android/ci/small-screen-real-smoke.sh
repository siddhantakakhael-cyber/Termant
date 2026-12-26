#!/usr/bin/env bash
# Optional real-model smoke on a CI host, not Android or a microphone test.
# Triggered only by an explicit commit marker. Downloads about 469 MiB and
# compiles the pinned llama.cpp; all files live in RUNNER_TEMP and are discarded.
set -euo pipefail
T="${RUNNER_TEMP:?}/small-screen-real"
mkdir -p "$T"
server_pid=
cleanup() {
  code=$?
  if [ -n "$server_pid" ]; then kill "$server_pid" 2>/dev/null || true; wait "$server_pid" 2>/dev/null || true; fi
  if [ "$code" -ne 0 ] && [ -f "$T/server.log" ]; then tail -60 "$T/server.log"; fi
  exit "$code"
}
trap cleanup EXIT

commit=b580dc116e822c85138c7dfcfc396ec60645cb23
model_url='https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67/qwen2.5-0.5b-instruct-q4_k_m.gguf'
model_hash=74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db
model_bytes=491400032
# Fail instead of accidentally testing a different engine or artifact if the
# app's installer changes. The URL is split in Java; check both components.
grep -Fq "$commit" android/src/com/termant/app/SmallScreenModel.java
grep -Fq "$model_hash" android/src/com/termant/app/SmallScreenModel.java
grep -Fq "$model_bytes" android/src/com/termant/app/SmallScreenModel.java
grep -Fq '9217f5db79a29953eb74d5343926648285ec7e67/qwen2.5-0.5b-instruct-q4_k_m.gguf' android/src/com/termant/app/SmallScreenModel.java

git init -q "$T/llama.cpp"
git -C "$T/llama.cpp" remote add origin https://github.com/ggml-org/llama.cpp
git -C "$T/llama.cpp" fetch -q --depth 1 origin "$commit"
git -C "$T/llama.cpp" checkout -q --detach FETCH_HEAD
cmake -S "$T/llama.cpp" -B "$T/llama.cpp/build" -DCMAKE_BUILD_TYPE=Release -DGGML_NATIVE=on -DLLAMA_CURL=off
cmake --build "$T/llama.cpp/build" --config Release --parallel 4 --target llama-server
curl -fL --retry 2 --connect-timeout 30 --max-time 1200 "$model_url" -o "$T/model.gguf"
[ "$(wc -c < "$T/model.gguf")" -eq "$model_bytes" ]
echo "$model_hash  $T/model.gguf" | sha256sum -c -
"$T/llama.cpp/build/bin/llama-server" -m "$T/model.gguf" --alias screen-small --jinja \
  --host 127.0.0.1 --port 18115 --ctx-size 1024 --threads 4 --parallel 1 > "$T/server.log" 2>&1 &
server_pid=$!
ready=
for _ in $(seq 1 180); do
  if curl --noproxy '*' -fsS --max-time 2 http://127.0.0.1:18115/health >/dev/null 2>&1; then ready=1; break; fi
  kill -0 "$server_pid" 2>/dev/null || { echo 'server exited before ready'; exit 1; }
  sleep 1
done
[ "$ready" = 1 ] || { echo 'server did not become ready'; exit 1; }
python3 android/ci/small-screen-real-smoke.py
