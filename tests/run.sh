#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

python3 tests/security/scan.py

if [[ -x android/gradlew ]]; then
  (cd android && ./gradlew test --offline || ./gradlew test)
else
  (cd android && gradle test)
fi

python3 -m http.server 8765 --directory android/app/src/main/assets >/tmp/chopchop-http.log 2>&1 &
SERVER_PID=$!
trap 'kill $SERVER_PID >/dev/null 2>&1 || true' EXIT
sleep 0.4

if [[ ! -d tests/node_modules/playwright ]]; then
  (cd tests && npm install)
fi
CHOP_URL=http://127.0.0.1:8765/ node tests/ui/run.mjs
CHOP_URL=http://127.0.0.1:8765/ node tests/ui/native-bridge.mjs
