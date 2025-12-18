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

if [ -f "logs/backend.pid" ]; then
  kill "$(cat logs/backend.pid)" 2>/dev/null || true
  rm -f logs/backend.pid
fi
if command -v pgrep >/dev/null 2>&1; then
  BACKEND_PIDS="$(pgrep -f \"ModulithWorkflowApplication\" || true)"
  if [ -n "$BACKEND_PIDS" ]; then
    kill $BACKEND_PIDS 2>/dev/null || true
  fi
fi
if [ -f "logs/frontend.pid" ]; then
  kill "$(cat logs/frontend.pid)" 2>/dev/null || true
  rm -f logs/frontend.pid
fi

if [ -n "$COMPOSE_CMD" ]; then
  $COMPOSE_CMD down
fi
echo "[stop] Stopped backend/frontend and infrastructure."
