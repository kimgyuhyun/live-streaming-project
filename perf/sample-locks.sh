#!/usr/bin/env bash
# 측정 중 계정 행 잠금 대기를 표본으로 남긴다(#81, PRD D4). 약 1초마다 enq: TX - row lock contention으로 기다리는 세션 수와 활성 세션 수.
# 같은 표본에서 기다리는 대상(#97)도 남긴다: 잠금을 기다리는 행의 객체(v$session.row_wait_obj#)와 기다리는 SQL(sql_id, 앞 80자).
# 사용: perf/sample-locks.sh <출력 CSV> <멈춤 파일>   — 저장소 루트에서. 멈춤 파일이 생기면 끝난다(donation-run.sh가 만든다).
#   대상은 <출력 CSV 이름>-targets.csv에 "time|object|sql_id|waiters|sql_text"로(SQL에 쉼표가 있어 | 로 나눈다)
# sqlplus 하나를 계속 열어 두고 질의를 흘려 보낸다(docker exec 한 번에 몇 초 걸려 매번 새로 붙으면 1초 간격이 안 된다).
# 앞뒤 누적 대기(v$system_event)는 donation-run.sh가 남긴다
set -euo pipefail
OUT="$1"; STOP="$2"
TARGETS="${OUT%.csv}-targets.csv"
echo "time,row_lock_waiters,active_sessions" > "$OUT"
echo "time|object|sql_id|waiters|sql_text" > "$TARGETS"
while [ ! -f "$STOP" ]; do
  echo "SELECT TO_CHAR(SYS_EXTRACT_UTC(SYSTIMESTAMP), 'HH24:MI:SS') || ',' || COUNT(CASE WHEN event = 'enq: TX - row lock contention' THEN 1 END) || ',' || COUNT(*) FROM v\$session WHERE type = 'USER' AND status = 'ACTIVE';"
  echo "SELECT 'W|' || TO_CHAR(SYS_EXTRACT_UTC(SYSTIMESTAMP), 'HH24:MI:SS') || '|' || NVL(o.object_name, '-') || '|' || s.sql_id || '|' || COUNT(*) || '|' || MAX(REPLACE(REPLACE(SUBSTR(q.sql_text, 1, 80), CHR(10), ' '), '|', ' ')) FROM v\$session s LEFT JOIN dba_objects o ON o.object_id = s.row_wait_obj# LEFT JOIN v\$sqlarea q ON q.sql_id = s.sql_id WHERE s.type = 'USER' AND s.status = 'ACTIVE' AND s.event = 'enq: TX - row lock contention' GROUP BY o.object_name, s.sql_id;"
  sleep 1
done | { printf 'set heading off pagesize 0 linesize 400\n'; cat; } | perf/donation-sql.sh system | tr -d '\r' \
  | awk -v out="$OUT" -v targets="$TARGETS" '
      /^W\|/ { sub(/^W\|/, ""); print >> targets; fflush(targets); next }
      { gsub(/ /, ""); if ($0 ~ /^[0-9:]+,[0-9]+,[0-9]+$/) { print >> out; fflush(out) } }' || true
