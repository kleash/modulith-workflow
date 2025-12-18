#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
LOG_DIR="$ROOT/logs"
mkdir -p "$LOG_DIR" data/sftp/inbound/sdw data/sftp/inbound/mx data/sftp/inbound/fide
rm -f "$LOG_DIR/backend.pid" "$LOG_DIR/frontend.pid"

# local-friendly defaults to avoid external dependencies
export SPRING_PROFILES_ACTIVE="${SPRING_PROFILES_ACTIVE:-dev}"
export JWT_SECRET="${JWT_SECRET:-dev-secret-key-1234567890-abcdef123456}"
if [ "${#JWT_SECRET}" -lt 32 ]; then
  echo "[start] JWT_SECRET is too short; using dev default (32+ chars)."
  export JWT_SECRET="dev-secret-key-1234567890-abcdef123456"
fi
export SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_SECRET_KEY="$JWT_SECRET"
export FIDE_API_URL="${FIDE_API_URL:-noop://fide}"
export WORKFLOW3_MODE="${WORKFLOW3_MODE:-push}"
export WORKFLOW3_ACK_TIMEOUT_SECONDS="${WORKFLOW3_ACK_TIMEOUT_SECONDS:-0}"
export WORKFLOW1_PULL_CRON="${WORKFLOW1_PULL_CRON:-0/5 * * * * *}"
export WORKFLOW2_PULL_CRON="${WORKFLOW2_PULL_CRON:-0/5 * * * * *}"
export WORKFLOW3_PULL_CRON="${WORKFLOW3_PULL_CRON:-0/5 * * * * *}"
DB_USER="${DB_USER:-modulith}"
DB_PASSWORD="${DB_PASSWORD:-modulith}"

if command -v docker-compose >/dev/null 2>&1; then
  COMPOSE_CMD="docker-compose"
elif command -v docker >/dev/null 2>&1; then
  COMPOSE_CMD="docker compose"
else
  echo "[start] docker-compose/compose not available."
  exit 1
fi

echo "[start] Bringing up infrastructure..."
$COMPOSE_CMD up -d

DB_PING_OK=true
if command -v nc >/dev/null 2>&1; then
  echo "[start] Waiting for MySQL on localhost:3306..."
  DB_READY=false
  for _ in {1..30}; do
    if nc -z localhost 3306 >/dev/null 2>&1; then
      echo "[start] MySQL is up."
      DB_READY=true
      break
    fi
    sleep 1
  done
  if [ "$DB_READY" = false ]; then
    echo "[start] MariaDB not reachable on 3306 after waiting."
    exit 1
  fi
else
  echo "[start] nc not found, proceeding without DB wait."
fi
if [ -n "$COMPOSE_CMD" ]; then
  DB_CONTAINER="$($COMPOSE_CMD ps -q mariadb 2>/dev/null || true)"
  if [ -n "$DB_CONTAINER" ]; then
    echo "[start] Checking MySQL readiness via mysqladmin..."
    DB_PING_OK=false
    for _ in {1..60}; do
      if docker exec "$DB_CONTAINER" mysqladmin ping -h 127.0.0.1 -u"$DB_USER" -p"$DB_PASSWORD" --silent >/dev/null 2>&1; then
        DB_PING_OK=true
        echo "[start] MySQL responded to mysqladmin."
        break
      fi
      sleep 1
    done
  fi
fi
if [ "$DB_PING_OK" = false ]; then
  echo "[start] MySQL not responding to mysqladmin."
  exit 1
fi

echo "[start] Building backend..."
./mvnw -q -DskipTests package

echo "[start] Launching backend..."
nohup ./mvnw -q spring-boot:run > "$LOG_DIR/backend.log" 2>&1 &
echo $! > "$LOG_DIR/backend.pid"

if [ -d "frontend" ] && command -v npm >/dev/null 2>&1; then
  echo "[start] Installing frontend deps (if needed) and starting dev server..."
  (cd frontend && npm install >/dev/null 2>&1 && nohup npm run start > "$LOG_DIR/frontend.log" 2>&1 & echo $! > "$LOG_DIR/frontend.pid")
elif [ -d "frontend" ]; then
  echo "[start] Skipping frontend start (npm not found)."
fi

echo "[start] Done. Backend log: logs/backend.log"
