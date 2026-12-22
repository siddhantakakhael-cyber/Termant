#!/bin/bash
# CI ONLY: local, deterministic provider failures and a free backup. It never
# contacts the backup provider. Used only in the disposable emulator's guest.
real="$HOME/.opencode/bin/opencode-real"
dir="$HOME/.cache/termant"
[ "$1" = run ] && { [ -e "$dir/ci-limit" ] || [ -e "$dir/ci-busy" ]; } || exec "$real" "$@"
model=; prev=
for a in "$@"; do [ "$prev" = --model ] && model=$a; prev=$a; done
echo "${model:-automatic}" >> "$dir/ci-calls.txt"
backup='openrouter/recursive/flint-v1.1:free'
if [ -e "$dir/ci-busy" ]; then
  if [ "$model" = "$backup" ]; then
    printf '> agent · fixture\nBUSY_BACKUP_OK\n'; exit 0
  fi
  printf '! retrying (attempt 1)\n'
  exec sleep 60 # silent pipe: only the watchdog can move on promptly
fi
if [ "$model" = "$backup" ]; then
  printf '> agent · fixture\nAGAIN\n'; exit 0
fi
if [ -e "$dir/ci-limit-first" ]; then
  rm -f "$dir/ci-limit-first"
  printf '> agent · fixture\n$ touch /root/limit-one\n'
  touch "$HOME/limit-one"
  printf '> agent · fixture\nFIRST\n'
fi
printf 'Error: Free usage limit reached. Connect a provider or switch models.\n'
exit 1
