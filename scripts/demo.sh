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

./scripts/seed.sh

SFTP_CONTAINER=""
if [ -n "$COMPOSE_CMD" ]; then
  SFTP_CONTAINER="$($COMPOSE_CMD ps -q sftp || true)"
fi
if [ -n "$SFTP_CONTAINER" ]; then
  docker exec "$SFTP_CONTAINER" sh -c "mkdir -p /home/fide/export && chown fide:fide /home/fide/export" >/dev/null 2>&1 || true
fi

rm -f data/sftp/inbound/mx/workflow2_mx.csv data/sftp/inbound/mx/workflow2_mx.csv.done
rm -f data/sftp/inbound/sdw/workflow1_sdw.txt data/sftp/inbound/sdw/workflow1_sdw.txt.done
rm -f data/sftp/inbound/fide/workflow3_fide.csv data/sftp/inbound/fide/workflow3_fide.csv.done

echo "[demo] Dropping MX trade type file for Workflow2..."
cp samples/workflow2_mx.csv data/sftp/inbound/mx/workflow2_mx.csv

echo "[demo] Dropping SDW file for Workflow1..."
cp samples/workflow1_sdw.txt data/sftp/inbound/sdw/workflow1_sdw.txt

echo "[demo] Dropping Fide trade file for Workflow3..."
cp samples/workflow3_fide.csv data/sftp/inbound/fide/workflow3_fide.csv

sleep 10
KAFKA_CONTAINER=""
if [ -n "$COMPOSE_CMD" ]; then
  KAFKA_CONTAINER="$($COMPOSE_CMD ps -q kafka || true)"
fi
if [ -n "$KAFKA_CONTAINER" ]; then
  echo "[demo] Sending SDW type responses and Murex ACKs for Workflow3 via Kafka (${KAFKA_CONTAINER})..."
  TRADE_IDS=()
  TYPE_CODES=()
  while IFS=, read -r id type _; do
    [ -z "$id" ] && continue
    TRADE_IDS+=("$id")
    TYPE_CODES+=("$type")
  done < samples/workflow3_fide.csv

  {
    for type in "${TYPE_CODES[@]}"; do
      printf '{"typeCode":"%s","status":"OK","description":"demo"}\n' "$type"
    done
  } | docker exec -i "$KAFKA_CONTAINER" kafka-console-producer --bootstrap-server localhost:9092 --topic sdw.trade-types.response.v1 >/dev/null

  {
    for id in "${TRADE_IDS[@]}"; do
      printf '{"correlationId":"%s","status":"ACK","message":"demo-ack"}\n' "$id"
    done
  } | docker exec -i "$KAFKA_CONTAINER" kafka-console-producer --bootstrap-server localhost:9092 --topic mx.trades.ack.v1 >/dev/null
else
  echo "[demo] Kafka container not running; skipping automated ACKs."
fi

echo "[demo] Files placed into inbound folders. Workflows will trigger shortly (push mode for W1/W2/W3)."
echo "[demo] Watch logs/backend.log for execution, UI at http://localhost:4200 once frontend is up."
