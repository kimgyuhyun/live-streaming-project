#!/usr/bin/env bash
# 측정 중 계정 행 잠금 대기를 표본으로 남긴다(#81, PRD D4). 약 1초마다 enq: TX - row lock contention으로 기다리는 세션 수와 활성 세션 수.
# 사용: perf/sample-locks.sh <출력 CSV> <멈춤 파일>   — 저장소 루트에서. 멈춤 파일이 생기면 끝난다(donation-run.sh가 만든다).
# sqlplus 하나를 계속 열어 두고 질의를 흘려 보낸다(docker exec 한 번에 몇 초 걸려 매번 새로 붙으면 1초 간격이 안 된다).
# 앞뒤 누적 대기(v$system_event)는 donation-run.sh가 남긴다
set -euo pipefail
OUT="$1"; STOP="$2"
echo "time,row_lock_waiters,active_sessions" > "$OUT"
while [ ! -f "$STOP" ]; do
  echo "SELECT TO_CHAR(SYS_EXTRACT_UTC(SYSTIMESTAMP), 'HH24:MI:SS') || ',' || COUNT(CASE WHEN event = 'enq: TX - row lock contention' THEN 1 END) || ',' || COUNT(*) FROM v\$session WHERE type = 'USER' AND status = 'ACTIVE';"
  sleep 1
done | { printf 'set heading off pagesize 0\n'; cat; } | perf/donation-sql.sh system | tr -d ' \r' | grep -E '^[0-9:]+,[0-9]+,[0-9]+$' >> "$OUT" || true
