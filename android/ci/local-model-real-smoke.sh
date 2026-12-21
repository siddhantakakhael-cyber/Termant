#!/usr/bin/env bash
# Optional, expensive host-only smoke for the exact Qwen weights and llama-server.
# Does not test Android, OpenCode, a microphone, or real device memory/performance.
set -euo pipefail
phase='setup'
server_pid=
cleanup() {
  code=$?
  [ -z "$server_pid" ] || kill "$server_pid" 2>/dev/null || true
  if [ "$code" -ne 0 ]; then echo "::error title=Local model smoke::$phase failed (exit $code)."; fi
  exit "$code"
}
trap cleanup EXIT
T="${RUNNER_TEMP:?}/real-local-smoke"
mkdir -p "$T"
phase='llama.cpp download'
git clone --depth 1 https://github.com/ggml-org/llama.cpp "$T/llama.cpp"
phase='llama.cpp build'
cmake -S "$T/llama.cpp" -B "$T/llama.cpp/build" -DCMAKE_BUILD_TYPE=Release -DGGML_NATIVE=on -DLLAMA_CURL=off >/dev/null
cmake --build "$T/llama.cpp/build" --config Release --parallel 4 --target llama-server llama-cli >/dev/null
phase='model download'
curl -fLsS --retry 2 --connect-timeout 30 --max-time 1200 \
  'https://huggingface.co/mradermacher/Huihui-Qwen3.5-4B-abliterated-i1-GGUF/resolve/main/Huihui-Qwen3.5-4B-abliterated.i1-Q4_K_M.gguf' \
  -o "$T/model.gguf"
[ "$(wc -c < "$T/model.gguf")" -eq 2707514944 ]
echo '7271e08993f5dbaf9c8fcdaf727c0fb2e42c21beea0d1f27e2a943bed4e81b64  '"$T/model.gguf" | sha256sum -c -
phase='installer CLI inference'
if ! timeout 300 "$T/llama.cpp/build/bin/llama-cli" -m "$T/model.gguf" -c 2048 --threads 2 \
  -p 'Reply with exactly: OK' -n 24 --no-display-prompt --reasoning off </dev/null > "$T/cli.log" 2>&1; then
  tail -35 "$T/cli.log"
  exit 1
fi
phase='llama-server loading'
"$T/llama.cpp/build/bin/llama-server" -m "$T/model.gguf" --alias qwen3.5-4b --jinja \
  --host 127.0.0.1 --port 18114 --ctx-size 2048 --threads 2 --reasoning off --parallel 1 > "$T/server.log" 2>&1 &
server_pid=$!
ready=
for _ in $(seq 1 180); do
  if curl --noproxy '*' -fsS --max-time 2 http://127.0.0.1:18114/health >/dev/null 2>&1; then ready=1; break; fi
  kill -0 "$server_pid" 2>/dev/null || { tail -20 "$T/server.log"; exit 1; }
  sleep 1
done
[ "$ready" = 1 ] || { tail -20 "$T/server.log"; exit 1; }
phase='recorded local text inference'
curl --noproxy '*' -fsS --max-time 300 http://127.0.0.1:18114/v1/chat/completions \
  -H 'Content-Type: application/json' \
  -d '{"model":"qwen3.5-4b","messages":[{"role":"user","content":"Reply with a short greeting."}],"max_tokens":24,"temperature":0}' > "$T/reply.json"
python3 - "$T/reply.json" <<'PY'
import json, sys
with open(sys.argv[1]) as f:
    result = json.load(f)
text = result['choices'][0]['message'].get('content', '').strip()
assert text, 'empty model reply'
print('Qwen real-model inference PASS (host only):', text[:120])
PY
echo '::notice title=Local model smoke::Real Qwen weights and llama-server returned text on an ARM host; Android and OpenCode were not tested.'
