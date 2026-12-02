#!/usr/bin/env bash
# 후원 측정 1회(#81 결정 6): 초기화 → k6(setup의 로그인·충전 → 워밍업 → 측정) → 원장 대조. 결과는 docs/perf/issue-${ISSUE:-81}/<이름>/
# 측정 전용 프로젝트(perf/compose.donation.yml)에만 쏜다. 저장소 루트에서:
#   CHANNEL=21 perf/donation-run.sh target-500-r1 load -e MODE=target -e RATE=500
#   CHANNEL=21 perf/donation-run.sh steps load -e MODE=steps
#   CHANNEL=21 perf/donation-run.sh repro-r1 repro
#   ISSUE=97 CHANNEL=21 perf/donation-run.sh target-100-r1 load -e MODE=target -e RATE=100   (결과 폴더만 바뀐다)
# 선택 환경변수: PERF_PROJECT(compose 프로젝트, 기본 live-streaming-perf), APP_REV(meta에 남길 앱 커밋),
#   SQL_REV(초기화·대조 SQL을 그 커밋의 perf/에서 읽는다 — 슬롯 표가 없는 기준선 DB를 잴 때)
# 필요: 루트 .env(PERF_PASSWORD 포함), CHANNEL(방송 중 데모 채널 ID)
# 종료 코드: k6 결과를 그대로(0 통과, 99 기준 미달 — 유효한 측정). 그 밖에는 도구 실패로
#   10 원장 대조 불일치(어긋난 계정이 0이 아니거나 못 읽음)  11 잠금 표본 실패(앞뒤 누적 대기·1초 표본)
#   12 k6가 0·99 외로 끝남  13 결과 폴더가 이미 있다(덮어쓰지 않는다)
# 표를 다시 만들 값은 meta.txt에 남긴다(*.log는 커밋되지 않는다)
set -euo pipefail
# Git Bash(Windows)가 /perf·/out 같은 컨테이너 경로를 윈도 경로로 바꾸지 않게
export MSYS_NO_PATHCONV=1
NAME="$1"; SCRIPT="$2"; shift 2
: "${CHANNEL:?CHANNEL(방송 중 채널 ID)이 필요하다}"
set -a; . ./.env; set +a
PERF_PROJECT="${PERF_PROJECT:-live-streaming-perf}"
export PERF_PROJECT
P="docker compose -p $PERF_PROJECT -f compose.yml -f perf/compose.perf.yml -f perf/compose.donation.yml"
ISSUE="${ISSUE:-81}"
DIR="docs/perf/issue-$ISSUE/$NAME"
if [ -e "$DIR" ]; then echo "결과 폴더가 이미 있다: $DIR" >&2; exit 13; fi
mkdir -p "$DIR"
# 집계로 감싸 언제나 한 행이 나온다(새 DB는 이 대기가 한 번도 없어 v$system_event에 행이 없다). 행이 없으면 조회 실패다
LOCK_EVENT="SELECT NVL(SUM(total_waits), 0) || ',' || NVL(ROUND(SUM(time_waited_micro) / 1000), 0) FROM v\$system_event WHERE event = 'enq: TX - row lock contention';"

perf_sql() {
  if [ -n "${SQL_REV:-}" ]; then git show "$SQL_REV:perf/$1"; else cat "perf/$1"; fi
}

# 못 읽으면 실패한다(0,0으로 채우지 않는다 — "대기 없음"으로 읽힌다)
lock_event() {
  printf 'set heading off\n%s\n' "$LOCK_EVENT" | perf/donation-sql.sh system | tr -d ' \r' | grep -E '^[0-9]+,[0-9]+$'
}

{
  echo "commit $(git rev-parse HEAD)"
  echo "worktree_changes $(git status --porcelain | wc -l)"
  echo "app ${APP_REV:-$(git rev-parse HEAD)}"
  echo "sql ${SQL_REV:-working tree}"
  echo "scripts_sha256 $(cat perf/donation-run.sh perf/donation-common.js "perf/donation-$SCRIPT.js" perf/sample-locks.sh perf/sample-stats.sh perf/donation-sql.sh | sha256sum | cut -c1-16)"
  echo "sql_sha256 $( { perf_sql donation-reset.sql; perf_sql donation-verify.sql; } | sha256sum | cut -c1-16)"
  echo "started $(date -u +%FT%TZ)"
  echo "script donation-$SCRIPT.js $*"
  echo "channel $CHANNEL"
  echo "project $PERF_PROJECT"
  echo "user_demo_stream $(docker ps --filter name=^live-streaming-demo-1$ --format '{{.Status}}' | head -1 | sed 's/^$/not running/')"
  echo "other_containers $(docker ps --format '{{.Names}}' | grep -vc "^$PERF_PROJECT-")"
} > "$DIR/meta.txt"

# 1) 초기화: 포인트 기록 전부 + 횟수 제한 기록
perf_sql "donation-reset.sql" | perf/donation-sql.sh app > /dev/null
$P exec -T redis redis-cli EVAL \
  "local n=0 for _,k in ipairs(redis.call('KEYS','point:rate:*')) do redis.call('DEL',k) n=n+1 end return n" 0 > /dev/null

# 2) 누적 잠금 대기(건수,ms) 앞 — 뒤와의 차이가 이번 측정 몫
echo "total_waits,time_waited_ms" > "$DIR/lock-event.csv"
BEFORE=$(lock_event) || { echo "lock_sample_failed before" >> "$DIR/meta.txt"; exit 11; }
echo "before,$BEFORE" >> "$DIR/lock-event.csv"
API_SINCE=$(date -u +%FT%TZ)

# 3) 자원 표본(k6가 끝나면 멈춘다). setup이 끝난 시각은 meta의 setup_done
perf/sample-stats.sh "$DIR/stats.csv" 3600 "$PERF_PROJECT" &
STATS=$!
STOP="$DIR/.stop"
rm -f "$STOP"
perf/sample-locks.sh "$DIR/locks.csv" "$STOP" &
LOCKS=$!
trap 'touch "$STOP"; kill $STATS 2>/dev/null || true' EXIT

set +e
# 비밀번호는 컨테이너 환경변수로만 넘긴다(명령 인자에 남지 않게). k6 2.x는 이 옵션이 있어야 환경변수를 읽는다
$P --profile perf run --rm -e PERF_PASSWORD k6 run -q --include-system-env-vars -e CHANNEL="$CHANNEL" "$@" \
  -e OUT="/out/issue-$ISSUE/$NAME/summary.json" "/perf/donation-$SCRIPT.js" 2>&1 | tee "$DIR/k6.log"
K6_EXIT=${PIPESTATUS[0]}
set -e
touch "$STOP"
kill $STATS 2>/dev/null || true
wait $LOCKS || true
rm -f "$STOP"

# 4) 연결 풀 대기: Hikari 30초 주기 통계(perf/compose.donation.yml이 DEBUG로 켠다)
echo "time,container,total,active,idle,waiting" > "$DIR/pool.csv"
for c in api-1 api-2; do
  $P logs --no-log-prefix --since "$API_SINCE" "$c" 2>/dev/null | tr -d '\r' \
    | sed -nE 's/^([0-9TZ:.+-]+) .*Pool stats \(total=([0-9]+)\/[0-9]+, idle=([0-9]+)\/[0-9]+, active=([0-9]+), waiting=([0-9]+)\).*/\1,'"$c"',\2,\4,\3,\5/p' \
    >> "$DIR/pool.csv" || true
done

# 5) 뒤: 누적 잠금 대기, 원장 대조(어긋난 계정 0이어야 한다), 재현이면 회원별 원장
AFTER=$(lock_event) || AFTER=""
echo "after,${AFTER:-failed}" >> "$DIR/lock-event.csv"
perf_sql "donation-verify.sql" | perf/donation-sql.sh app > "$DIR/verify.txt" || true
if [ "$SCRIPT" = repro ]; then
  perf/donation-sql.sh app < perf/donation-repro-check.sql > "$DIR/repro-check.txt"
fi
MISMATCHED=$(tr -d '\r' < "$DIR/verify.txt" | awk 'NF==2 && $1 ~ /^[0-9]+$/ {print $2}')
SETUP_DONE=$(sed -nE 's/.*setup done ([0-9T:.Z-]+).*/\1/p' "$DIR/k6.log" | head -1)
LOCK_ROWS=$(( $(wc -l < "$DIR/locks.csv") - 1 ))
{
  echo "ended $(date -u +%FT%TZ)"
  echo "setup_done ${SETUP_DONE:-없음}"
  echo "measure_start setup_done + 30s warmup"
  echo "lock_samples $LOCK_ROWS"
  echo "lock_target_samples $(( $(wc -l < "$DIR/locks-targets.csv") - 1 ))"
  echo "pool_samples $(( $(wc -l < "$DIR/pool.csv") - 1 ))"
  echo "k6 exit $K6_EXIT"
  echo "mismatched ${MISMATCHED:-못 읽음}"
} >> "$DIR/meta.txt"
cat "$DIR/verify.txt"
echo "k6 exit $K6_EXIT"
if [ "$K6_EXIT" != 0 ] && [ "$K6_EXIT" != 99 ]; then exit 12; fi
if [ "${MISMATCHED:-x}" != 0 ]; then exit 10; fi
# 1초 표본이 60개도 안 되거나(부하 구간은 3분 이상) 뒤 누적 대기를 못 읽었으면 잠금 표본 실패
if [ -z "$AFTER" ] || [ "$LOCK_ROWS" -lt 60 ]; then echo "lock_sample_failed" >> "$DIR/meta.txt"; exit 11; fi
exit "$K6_EXIT"
