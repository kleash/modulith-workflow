#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
mkdir -p samples data/sftp/inbound/sdw data/sftp/inbound/mx data/sftp/inbound/fide

cat > samples/workflow1_sdw.txt <<'EOF'
TRADE1,EQ,100
TRADE2,EQ,200
EOF

cat > samples/workflow2_mx.csv <<'EOF'
EQ,Equity
FI,FixedIncome
EOF

cat > samples/workflow3_fide.csv <<'EOF'
T1,EQ,Payload1
T2,FI,Payload2
EOF

echo "[seed] Sample files created in samples/ and ready for demo."
