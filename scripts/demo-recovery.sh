#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

API_BASE_URL="${API_BASE_URL:-http://localhost:8080}"
JWT_SECRET="${JWT_SECRET:-dev-secret-key-1234567890-abcdef123456}"
JWT_ROLES="${JWT_ROLES:-OPS_ADMIN OPS_WRITE OPS_READ}"
POLL_INTERVAL="${POLL_INTERVAL:-2}"
POLL_TIMEOUT="${POLL_TIMEOUT:-120}"
export JWT_SECRET JWT_ROLES

if ! command -v curl >/dev/null 2>&1; then
  echo "[demo-recovery] curl is required." >&2
  exit 1
fi
if ! command -v python3 >/dev/null 2>&1; then
  echo "[demo-recovery] python3 is required." >&2
  exit 1
fi
if [ "${#JWT_SECRET}" -lt 32 ]; then
  echo "[demo-recovery] JWT_SECRET must be at least 32 characters." >&2
  exit 1
fi

if ! curl -sf "${API_BASE_URL}/actuator/health" >/dev/null; then
  echo "[demo-recovery] Backend not reachable at ${API_BASE_URL} (start with scripts/start.sh)." >&2
  exit 1
fi

COMPOSE_CMD=""
if command -v docker-compose >/dev/null 2>&1; then
  COMPOSE_CMD="docker-compose"
elif command -v docker >/dev/null 2>&1; then
  COMPOSE_CMD="docker compose"
fi

SFTP_CONTAINER=""
if [ -n "$COMPOSE_CMD" ]; then
  SFTP_CONTAINER="$($COMPOSE_CMD ps -q sftp 2>/dev/null || true)"
fi
if [ -z "$SFTP_CONTAINER" ]; then
  echo "[demo-recovery] SFTP container not running; start docker-compose first." >&2
  exit 1
fi

generate_jwt() {
  python3 - <<'PY'
import base64
import hashlib
import hmac
import json
import os
import time

secret = os.environ.get("JWT_SECRET", "dev-secret-key-1234567890-abcdef123456").encode()
roles = os.environ.get("JWT_ROLES", "OPS_ADMIN OPS_WRITE OPS_READ").split()
now = int(time.time())

header = {"alg": "HS256", "typ": "JWT"}
payload = {
    "sub": "demo-recovery",
    "roles": roles,
    "iat": now,
    "exp": now + 3600
}

def b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")

segments = [
    b64url(json.dumps(header, separators=(",", ":")).encode()),
    b64url(json.dumps(payload, separators=(",", ":")).encode()),
]
signing_input = ".".join(segments).encode()
signature = hmac.new(secret, signing_input, hashlib.sha256).digest()
segments.append(b64url(signature))
print(".".join(segments))
PY
}

TOKEN="$(generate_jwt)"
AUTH_HEADER="Authorization: Bearer ${TOKEN}"

api_call() {
  local method="$1"
  local path="$2"
  local data="${3:-}"
  local response http_code body
  if [ "$method" = "GET" ]; then
    response=$(curl -sS -H "$AUTH_HEADER" -w "\n%{http_code}" "${API_BASE_URL}${path}")
  else
    response=$(curl -sS -H "$AUTH_HEADER" -H "Content-Type: application/json" -d "$data" -w "\n%{http_code}" "${API_BASE_URL}${path}")
  fi
  http_code="$(printf '%s' "$response" | tail -n1)"
  body="$(printf '%s' "$response" | sed '$d')"
  if [[ "$http_code" != 2* ]]; then
    echo "[demo-recovery] ${method} ${path} failed: ${http_code} ${body}" >&2
    return 1
  fi
  printf '%s' "$body"
}

ensure_export_dir() {
  for _ in {1..10}; do
    if docker exec "$SFTP_CONTAINER" sh -c "id fide >/dev/null 2>&1"; then
      break
    fi
    sleep 1
  done
  docker exec "$SFTP_CONTAINER" sh -c "mkdir -p /home/fide/export && chown fide:users /home/fide/export && chmod 775 /home/fide/export" >/dev/null 2>&1 || true
}

remove_export_dir() {
  docker exec "$SFTP_CONTAINER" sh -c "rm -rf /home/fide/export" >/dev/null 2>&1 || true
}

find_file_info() {
  local workflow="$1"
  local file_name="$2"
  local json
  json="$(api_call GET "/api/files/inbox?workflow=${workflow}")"
  JSON="$json" python3 - "$file_name" <<'PY'
import json
import os
import sys

name = sys.argv[1]
data = json.loads(os.environ.get("JSON", "[]"))
for item in data:
    if item.get("fileName") == name:
        export_error = item.get("exportError") or ""
        print(f"{item.get('id','')}|{item.get('status','')}|{item.get('attempt','')}|{export_error}")
        sys.exit(0)
sys.exit(1)
PY
}

wait_for_file_status() {
  local workflow="$1"
  local file_name="$2"
  local expected="$3"
  local timeout="${4:-$POLL_TIMEOUT}"
  local start
  start="$(date +%s)"
  local last_status=""
  while true; do
    if info="$(find_file_info "$workflow" "$file_name" 2>/dev/null)"; then
      IFS='|' read -r file_id status _ export_error <<< "$info"
      last_status="$status"
      if [[ ",${expected}," == *",${status},"* ]]; then
        printf '%s' "$info"
        return 0
      fi
    fi
    if (( $(date +%s) - start > timeout )); then
      echo "[demo-recovery] Timeout waiting for ${workflow} ${file_name} status ${expected} (last=${last_status})" >&2
      return 1
    fi
    sleep "$POLL_INTERVAL"
  done
}

wait_for_export_error() {
  local workflow="$1"
  local file_name="$2"
  local timeout="${3:-$POLL_TIMEOUT}"
  local start
  start="$(date +%s)"
  while true; do
    if info="$(find_file_info "$workflow" "$file_name" 2>/dev/null)"; then
      IFS='|' read -r _ status _ export_error <<< "$info"
      if [ -n "$export_error" ] && [ "$status" != "EXPORTED" ]; then
        printf '%s' "$info"
        return 0
      fi
    fi
    if (( $(date +%s) - start > timeout )); then
      echo "[demo-recovery] Timeout waiting for export error on ${workflow} ${file_name}" >&2
      return 1
    fi
    sleep "$POLL_INTERVAL"
  done
}

fetch_trade_correlations() {
  local file_id="$1"
  local json
  json="$(api_call GET "/api/trades?fileId=${file_id}&status=SENT_MUREX")"
  JSON="$json" python3 - <<'PY'
import json
import os
import sys

data = json.loads(os.environ.get("JSON", "[]"))
ids = [t.get("mxCorrelationId") for t in data if t.get("mxCorrelationId")]
print("\n".join(ids))
PY
}

manual_ack_trade() {
  local corr_id="$1"
  local reason="$2"
  local payload
  payload=$(cat <<JSON
{"correlationId":"${corr_id}","target":"MUREX","status":"ACK","message":"demo-ack","payload":null,"force":false,"dryRun":false,"reason":"${reason}"}
JSON
)
  api_call POST "/ops/workflow3/acks/manual" "$payload" >/dev/null
}

mkdir -p data/sftp/inbound/sdw data/sftp/inbound/mx data/sftp/inbound/fide
rm -f data/sftp/inbound/sdw/000-w1-bad-* data/sftp/inbound/sdw/000-w1-bad-*.done
rm -f data/sftp/inbound/mx/000-w2-types-* data/sftp/inbound/mx/000-w2-types-*.done
rm -f data/sftp/inbound/fide/000-w3-acks-* data/sftp/inbound/fide/000-w3-acks-*.done
rm -f data/sftp/inbound/fide/000-w3-exportfail-* data/sftp/inbound/fide/000-w3-exportfail-*.done

echo "[demo-recovery] Scenario 1: W1 transform fail -> patch -> retry."
w1_file="000-w1-bad-$(date +%s).txt"
w1_path="data/sftp/inbound/sdw/${w1_file}"
python3 - <<PY
import time
payload = b"\\xff\\xfe" + str(time.time()).encode("ascii")
with open("${w1_path}", "wb") as f:
    f.write(payload)
PY
info="$(wait_for_file_status "workflow1" "$w1_file" "FAILED")"
IFS='|' read -r w1_id _ _ _ <<< "$info"
cat > "$w1_path" <<'EOF'
TRADE1,EQ,100
TRADE2,FI,200
EOF
api_call POST "/ops/workflow1/files/${w1_id}/retry/archive" \
  '{"source":"INPUT","force":false,"dryRun":false,"reason":"demo-recovery patch archive"}' >/dev/null
api_call POST "/ops/workflow1/files/${w1_id}/retry/transform" \
  '{"patchArtifactId":null,"dryRun":false,"reason":"demo-recovery retry transform"}' >/dev/null
api_call POST "/ops/workflow1/files/${w1_id}/retry/send" \
  '{"overrideRemote":null,"force":false,"dryRun":false,"reason":"demo-recovery retry send"}' >/dev/null
wait_for_file_status "workflow1" "$w1_file" "SENT" >/dev/null
echo "[demo-recovery] Scenario 1 complete (fileId=${w1_id})."
mv "$w1_path" "${w1_path}.done" 2>/dev/null || true

echo "[demo-recovery] Scenario 2: W3 waiting acks -> manual injection -> export."
ensure_export_dir
w2_file="000-w2-types-$(date +%s).csv"
w2_path="data/sftp/inbound/mx/${w2_file}"
w2_stamp="$(date +%s)"
cat > "$w2_path" <<EOF
EQ,Equity,${w2_stamp}
FI,FixedIncome,${w2_stamp}
EOF
wait_for_file_status "workflow2" "$w2_file" "PARSED" >/dev/null
w3_file="000-w3-acks-$(date +%s).csv"
w3_path="data/sftp/inbound/fide/${w3_file}"
w3_stamp="$(date +%s)"
w3_trade_a="T${w3_stamp}A"
w3_trade_b="T${w3_stamp}B"
cat > "$w3_path" <<EOF
${w3_trade_a},EQ,Payload1,${w3_stamp}
${w3_trade_b},FI,Payload2,${w3_stamp}
EOF
info="$(wait_for_file_status "workflow3" "$w3_file" "AWAITING_ACKS,EXPORT_PENDING")"
IFS='|' read -r w3_id _ _ _ <<< "$info"
correlations="$(fetch_trade_correlations "$w3_id")"
if [ -z "$correlations" ]; then
  echo "[demo-recovery] No SENT_MUREX trades found for file ${w3_id}." >&2
  exit 1
fi
while IFS= read -r corr_id; do
  [ -z "$corr_id" ] && continue
  manual_ack_trade "$corr_id" "demo-recovery manual ack"
done <<< "$correlations"
wait_for_file_status "workflow3" "$w3_file" "EXPORTED" >/dev/null
echo "[demo-recovery] Scenario 2 complete (fileId=${w3_id})."
mv "$w2_path" "${w2_path}.done" 2>/dev/null || true
mv "$w3_path" "${w3_path}.done" 2>/dev/null || true

echo "[demo-recovery] Scenario 3: W3 export fail -> retry export-only."
remove_export_dir
w3_fail_file="000-w3-exportfail-$(date +%s).csv"
w3_fail_path="data/sftp/inbound/fide/${w3_fail_file}"
w3_fail_stamp="$(date +%s)"
w3_fail_trade_a="T${w3_fail_stamp}A"
w3_fail_trade_b="T${w3_fail_stamp}B"
cat > "$w3_fail_path" <<EOF
${w3_fail_trade_a},EQ,Payload3,${w3_fail_stamp}
${w3_fail_trade_b},FI,Payload4,${w3_fail_stamp}
EOF
info="$(wait_for_file_status "workflow3" "$w3_fail_file" "AWAITING_ACKS,EXPORT_PENDING")"
IFS='|' read -r w3_fail_id _ _ _ <<< "$info"
correlations="$(fetch_trade_correlations "$w3_fail_id")"
if [ -z "$correlations" ]; then
  echo "[demo-recovery] No SENT_MUREX trades found for file ${w3_fail_id}." >&2
  exit 1
fi
while IFS= read -r corr_id; do
  [ -z "$corr_id" ] && continue
  manual_ack_trade "$corr_id" "demo-recovery manual ack for export failure"
done <<< "$correlations"
wait_for_export_error "workflow3" "$w3_fail_file" >/dev/null
ensure_export_dir
api_call POST "/ops/workflow3/files/${w3_fail_id}/retry/export" \
  '{"force":false,"dryRun":false,"reason":"demo-recovery retry export"}' >/dev/null
wait_for_file_status "workflow3" "$w3_fail_file" "EXPORTED" >/dev/null
echo "[demo-recovery] Scenario 3 complete (fileId=${w3_fail_id})."
mv "$w3_fail_path" "${w3_fail_path}.done" 2>/dev/null || true

echo "[demo-recovery] All recovery scenarios completed. Review logs/backend.log for audit entries and alerts."
