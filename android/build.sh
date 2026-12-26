#!/usr/bin/env bash
# Stable entrypoint for local builds and CI. The build itself stays in build-real.sh.
set -euo pipefail
exec bash "$(dirname "$0")/build-real.sh" "$@"
