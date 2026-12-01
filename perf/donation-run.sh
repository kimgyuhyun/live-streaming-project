#!/usr/bin/env bash
# 후원 측정 1회(#81 결정 6): 초기화 → k6(setup의 로그인·충전 → 워밍업 → 측정) → 원장 대조. 결과는 docs/perf/issue-81/<이름>/
# 측정 전용 프로젝트(perf/compose.donation.yml)에만 쏜다. 저장소 루트에서:
#   CHANNEL=21 perf/donation-run.sh target-500-r1 load -e MODE=target -e RATE=500
#   CHANNEL=21 perf/donation-run.sh steps load -e MODE=steps
#   CHANNEL=21 perf/donation-run.sh repro-r1 repro
# 필요: 루트 .env(PERF_PASSWORD 포함), CHANNEL(방송 중 데모 채널 ID)
set -euo pipefail
# Git Bash(Windows)가 /perf·/out 같은 컨테이너 경로를 윈도 경로로 바꾸지 않게
export MSYS_NO_PATHCONV=1
NAME="$1"; SCRIPT="$2"; shift 2
: "${CHANNEL:?CHANNEL(방송 중 채널 ID)이 필요하다}"
set -a; . ./.env; set +a
P="docker compose -p live-streaming-perf -f compose.yml -f perf/compose.perf.yml -f perf/compose.donation.yml"
DIR="docs/perf/issue-81/$NAME"
mkdir -p "$DIR"
LOCK_EVENT="SELECT total_waits || ',' || ROUND(time_waited_micro / 1000) FROM v\$system_event WHERE event = 'enq: TX - row lock contention';"

lock_event() {
  printf 'set heading off\n%s\n' "$LOCK_EVENT" | perf/donation-sql.sh system | tr -d ' \r' | grep -E '^[0-9]+,[0-9]+$' || echo "0,0"
}

{
  echo "commit $(git rev-parse HEAD)"
  echo "started $(date -u +%FT%TZ)"
  echo "script donation-$SCRIPT.js $*"
  echo "channel $CHANNEL"
} > "$DIR/meta.txt"

# 1) 초기화: 포인트 기록 전부 + 횟수 제한 기록
perf/donation-sql.sh app < perf/donation-reset.sql > /dev/null
$P exec -T redis redis-cli EVAL \
  "local n=0 for _,k in ipairs(redis.call('KEYS','point:rate:*')) do redis.call('DEL',k) n=n+1 end return n" 0 > /dev/null

# 2) 누적 잠금 대기(건수,ms) 앞 — 뒤와의 차이가 이번 측정 몫
echo "total_waits,time_waited_ms" > "$DIR/lock-event.csv"
echo "before,$(lock_event)" >> "$DIR/lock-event.csv"

# 3) 자원 표본(k6가 끝나면 멈춘다). setup이 끝난 시각은 k6.log의 "setup done"
perf/sample-stats.sh "$DIR/stats.csv" 3600 live-streaming-perf &
STATS=$!
STOP="$DIR/.stop"
rm -f "$STOP"
perf/sample-locks.sh "$DIR/locks.csv" "$STOP" &
LOCKS=$!
trap 'touch "$STOP"; kill $STATS 2>/dev/null || true' EXIT

set +e
# 비밀번호는 컨테이너 환경변수로만 넘긴다(명령 인자에 남지 않게). k6 2.x는 이 옵션이 있어야 환경변수를 읽는다
$P --profile perf run --rm -e PERF_PASSWORD k6 run -q --include-system-env-vars -e CHANNEL="$CHANNEL" "$@" \
  -e OUT="/out/issue-81/$NAME/summary.json" "/perf/donation-$SCRIPT.js" 2>&1 | tee "$DIR/k6.log"
K6_EXIT=${PIPESTATUS[0]}
set -e
touch "$STOP"
kill $STATS 2>/dev/null || true
wait $LOCKS || true
rm -f "$STOP"

# 4) 뒤: 누적 잠금 대기, 원장 대조(어긋난 계정 0이어야 한다), 재현이면 회원별 원장
echo "after,$(lock_event)" >> "$DIR/lock-event.csv"
perf/donation-sql.sh app < perf/donation-verify.sql > "$DIR/verify.txt"
if [ "$SCRIPT" = repro ]; then
  perf/donation-sql.sh app < perf/donation-repro-check.sql > "$DIR/repro-check.txt"
fi
{ echo "ended $(date -u +%FT%TZ)"; echo "k6 exit $K6_EXIT"; } >> "$DIR/meta.txt"
cat "$DIR/verify.txt"
echo "k6 exit $K6_EXIT"
