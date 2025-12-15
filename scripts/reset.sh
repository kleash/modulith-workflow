#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if command -v docker-compose >/dev/null 2>&1; then
  COMPOSE_CMD="docker-compose"
elif command -v docker >/dev/null 2>&1; then
  COMPOSE_CMD="docker compose"
else
  COMPOSE_CMD=""
fi

./scripts/stop.sh
if [ -n "$COMPOSE_CMD" ]; then
  $COMPOSE_CMD down -v
fi
rm -rf data/local-storage data/sftp logs/*.pid
echo "[reset] Environment reset and volumes removed."
