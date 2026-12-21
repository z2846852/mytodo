#!/usr/bin/env bash
# Never place a signing credential on CLI arguments or in GITHUB_ENV.
set +x
set -euo pipefail
umask 077
MYTODO_KEYSTORE="$(mktemp "$RUNNER_TEMP/mytodo-signing.XXXXXXXX.p12")"
export MYTODO_KEYSTORE
trap 'rm -f -- "$MYTODO_KEYSTORE"' EXIT
python3 scripts/todo_signing_binding.py exec-release
