#!/usr/bin/env bash
# 회차 하나를 donation-run.sh로 돌리면서, 측정 구간(setup_done + 30초부터 180초) 앞뒤로 Oracle 누적값을 찍는다(#97 진단).
# SQL별 CPU(v$sqlarea), 대기 이벤트(v$system_event), 시간 모델(v$sys_time_model), 커밋·redo(v$sysstat)의 구간 차이를
# 결과 폴더의 diag-summary.txt에 남긴다. 표본 조회 두 번(각 1~2초)이 측정 중 Oracle에 더해진다.
# 사용(저장소 루트): ISSUE=97/slots CHANNEL=2 PERF_PROJECT=live-streaming-perf97 perf/donation-diag.sh 회차이름 -e MODE=target -e RATE=500
# 종료 코드: donation-run.sh의 종료 코드. 단, 표본을 못 찍었으면 14
set -uo pipefail
NAME="${1:?회차 이름}"; shift
DIR="docs/perf/issue-$ISSUE/$NAME"
[ -e "$DIR" ] && { echo "이미 있음: $DIR" >&2; exit 13; }

perf/donation-run.sh "$NAME" load "$@" > /dev/null 2>&1 &
RUN=$!

# setup이 끝날 때까지(최대 15분, 회차가 먼저 끝나면 멈춘다)
for _ in $(seq 1 900); do
  grep -q 'setup done' "$DIR/k6.log" 2>/dev/null && break
  kill -0 $RUN 2>/dev/null || break
  sleep 1
done
SNAP=0
if grep -q 'setup done' "$DIR/k6.log" 2>/dev/null; then
  sleep 30
  date -u +%FT%TZ > "$DIR/diag-a.time"; perf/donation-sql.sh system < perf/donation-diag.sql > "$DIR/diag-a.csv" 2>&1 && SNAP=$((SNAP+1))
  sleep 180
  date -u +%FT%TZ > "$DIR/diag-b.time"; perf/donation-sql.sh system < perf/donation-diag.sql > "$DIR/diag-b.csv" 2>&1 && SNAP=$((SNAP+1))
fi
wait $RUN; CODE=$?
[ "$SNAP" = 2 ] || { echo "diag_snapshots $SNAP/2" >> "$DIR/meta.txt"; exit 14; }
node perf/donation-diag-diff.mjs "$DIR" > "$DIR/diag-summary.txt" || exit 14
exit $CODE
