#!/usr/bin/env bash
# 채팅 전달 지연 측정(#70) 실행기. 승인된 계획(docs/result/scenarios/issue-70.md "측정 계획")을 묶음 하나씩 끝까지 돈다.
# 측정 전용 프로젝트(perf/compose.chat.yml)에만 쏜다. 저장소 루트에서:
#   perf/chat-run.sh selftest           k6 없이 판정 규칙을 픽스처로 확인
#   CHANNEL=3 perf/chat-run.sh smoke    스모크 target·steps (판정하지 않는다)
#   CHANNEL=3 perf/chat-run.sh dryrun   main과 같은 흐름을 시간만 줄여 한 바퀴(결과는 dryrun/, 판정하지 않는다)
#   CHANNEL=3 perf/chat-run.sh main     거친 계단 → 촘촘한 계단(조건부) → 판정 4조합 × 3(조기 멈춤) → 불합격 조합 직결 진단
# 결과는 docs/perf/issue-70/<이름>/ (summary.json, k6.log, stats.csv, upstream.txt, meta.txt), 회차마다 progress.log에 한 줄
# 멈추는 경우(실행 전체): 결과를 못 읽음·결과 폴더가 이미 있음(종료 1),
#   도구 문제 — k6 비정상 종료·보낸 수 ≠ 계획·못 보냄·연결 실패·거절·보내기 타이머 지연(종료 2), 예산 1.5배(종료 3),
#   스모크 회차 안의 준비가 본 측정 부하의 20%를 넘음(종료 4), 측정 전 사전 점검 실패(perf-guard preflight 종료 코드 30~33 그대로)
# 필요: 루트 .env, CHANNEL(방송 중 데모 채널 ID), perf/.secrets/chat-sessions.json(chat-prepare.js),
#   C:/dev-standards(load-test 스킬의 perf-guard.mjs — 다른 위치면 PERF_GUARD로 준다)
set -euo pipefail
# bash 5.2는 $( ) 안에서 set -e를 끈다. 값을 못 읽은 채 분기하지 않게 켠다
shopt -s inherit_errexit
P="docker compose -p live-streaming-perf -f compose.yml -f perf/compose.perf.yml -f perf/compose.chat.yml"
GUARD="${PERF_GUARD:-C:/dev-standards/skills/load-test/scripts/perf-guard.mjs}"
# 예산은 측정 계획 하나의 누적이다(스모크·드라이런·재개 포함). 처음 시작 시각을 PLAN_DIR/plan-start에 남기고 이어 읽는다
PLAN_DIR=docs/perf/issue-70
BUDGET_START=""
ROOT=docs/perf/issue-70
PROGRESS=""
RUN_NO=0
RUN_TOTAL=0
# stop()을 거치지 않는 실패(docker·git 등)도 진행 로그에 흔적을 남긴다
trap 'CODE=$?; [ -n "$PROGRESS" ] && echo "$(date -u +%H:%M:%S) EXIT code=$CODE line=$LINENO" >> "$PROGRESS"' EXIT

stop() {
  local CODE="$1"; shift
  echo "STOP: $*" >&2
  if [ -n "$PROGRESS" ]; then echo "$(date -u +%H:%M:%S) STOP: $*" >> "$PROGRESS"; fi
  exit "$CODE"
}

# 측정을 시작하는 모드(smoke·dryrun·main)마다 먼저 부른다: 예산 시작 시각을 잇고, 사전 점검(perf lint,
# 다른 측정 스택, 돌고 있는 빌드·테스트, 이유 없는 새 스택)을 통과해야 회차를 돈다. 결과는 host-before-<모드>.txt
begin() {
  mkdir -p "$PLAN_DIR"
  [ -f "$PLAN_DIR/plan-start" ] || date +%s > "$PLAN_DIR/plan-start"
  BUDGET_START=$(cat "$PLAN_DIR/plan-start")
  local RC=0
  node "$GUARD" preflight --project live-streaming-perf --prefix live-streaming-perf \
    --out "$PLAN_DIR/host-before-$1.txt" || RC=$?
  if [ "$RC" != 0 ]; then stop "$RC" "사전 점검 실패 — $PLAN_DIR/host-before-$1.txt"; fi
}

# summary.json의 값 하나. 못 읽으면 실행 전체를 멈춘다(빈 값으로 분기하지 않는다)
value() {
  local OUT
  # 오류 메시지는 stderr로 그대로 흘리고 값에는 섞지 않는다
  OUT=$(node perf/chat-check.mjs value "$@") || stop 1 "결과를 못 읽었다: $*"
  echo "$OUT"
}

# 회차 하나: 자원 표본 + k6 + 서버별 연결 수 + 도구 유효성 확인 + 진행 로그 한 줄
#   run_one <폴더 이름> <진행 로그 이름> -e ...
run_one() {
  : "${CHANNEL:?CHANNEL(방송 중 채널 ID)이 필요하다}"
  local NAME="$1" LABEL="$2"; shift 2
  local DIR="$ROOT/$NAME"
  RUN_NO=$((RUN_NO + 1))
  # 폴더가 있으면 k6가 결과를 쓰기 전에 죽었을 때 옛 summary.json으로 통과한다
  if [ -e "$DIR" ]; then stop 1 "$DIR 가 이미 있다(옛 결과를 옮기고 다시 돌린다)"; fi
  mkdir -p "$DIR"
  local STARTED
  STARTED=$(date -u +%FT%TZ)
  {
    echo "commit $(git rev-parse HEAD)"
    echo "started $STARTED"
    echo "script chat-load.js $*"
    echo "channel $CHANNEL"
  } > "$DIR/meta.txt"
  perf/sample-stats.sh "$DIR/stats.csv" 3600 live-streaming-perf &
  local STATS=$!
  local K6_EXIT=0 LAUNCHED LOAD_END SETUP_DONE
  LAUNCHED=$(date -u +%FT%TZ)
  # Git Bash(Windows)가 /perf·/out 같은 컨테이너 경로를 윈도 경로로 바꾸지 않게 — docker 호출에만 붙인다
  MSYS_NO_PATHCONV=1 $P --profile perf run --rm k6 run -q -e CHANNEL="$CHANNEL" "$@" \
    -e OUT="/out/${DIR#docs/perf/}/summary.json" /perf/chat-load.js > "$DIR/k6.log" 2>&1 || K6_EXIT=$?
  LOAD_END=$(date -u +%FT%TZ)
  # 준비 시간을 재는 경계(perf-guard prep-ratio). setup이 일을 하면 "setup done" 시각, 아니면 k6를 띄운 시각
  SETUP_DONE=$(sed -nE 's/.*setup done ([0-9T:.Z-]+).*/\1/p' "$DIR/k6.log" | head -n 1)
  { echo "load_start ${SETUP_DONE:-$LAUNCHED}"; echo "load_end $LOAD_END"; } >> "$DIR/meta.txt"
  kill $STATS 2>/dev/null || true
  wait $STATS 2>/dev/null || true
  # nginx는 WebSocket 요청을 연결이 닫힐 때 남긴다. 어느 Spring에 붙었는지 센다
  MSYS_NO_PATHCONV=1 $P logs --no-log-prefix --since "$STARTED" nginx 2>/dev/null | grep 'GET /ws/chat' \
    | grep -o 'upstream=[^ ]*' | sort | uniq -c > "$DIR/upstream.txt" || true
  { echo "ended $(date -u +%FT%TZ)"; echo "k6 exit $K6_EXIT"; } >> "$DIR/meta.txt"
  echo "== $NAME (k6 exit $K6_EXIT)"
  grep -v '^time=' "$DIR/k6.log" | tail -n 17
  cat "$DIR/upstream.txt"

  local LINE="[$RUN_NO/$RUN_TOTAL] $LABEL $(date -u +%H:%M:%S) k6=$K6_EXIT"
  # 0 = 기준 통과, 99 = 기준(thresholds) 넘음. 그 밖은 k6가 제대로 끝나지 않은 것
  if [ "$K6_EXIT" != 0 ] && [ "$K6_EXIT" != 99 ]; then
    echo "$LINE" >> "$PROGRESS"
    stop 2 "$NAME k6 종료 코드 $K6_EXIT"
  fi
  local CHECK CHECK_EXIT=0
  CHECK=$(node perf/chat-check.mjs check "$DIR/summary.json" 2>&1) || CHECK_EXIT=$?
  if [ "$CHECK_EXIT" != 0 ]; then
    echo "$LINE $CHECK" >> "$PROGRESS"
    stop "$CHECK_EXIT" "$NAME 도구 확인 실패: $CHECK"
  fi
  local LAST P95
  LAST=$(node -e 'console.log(JSON.parse(require("fs").readFileSync(process.argv[1], "utf8")).plan.phases.at(-1).name)' "$DIR/summary.json")
  P95=$(value "$DIR/summary.json" "chat_delivery_ms{phase:$LAST}" 'p(95)') || exit 1
  echo "$LINE $CHECK upstream=$(awk '{printf "%s/", $1}' "$DIR/upstream.txt") ${LAST}_p95=$P95 OK" >> "$PROGRESS"
}

# 실제 소요가 예산(분)의 1.5배를 넘으면 남은 회차를 돌지 않는다
check_budget() {
  local LIMIT=$(( $1 * 60 * 3 / 2 ))
  if [ $(( $(date +%s) - BUDGET_START )) -gt "$LIMIT" ]; then
    stop 3 "예산 $1분의 1.5배를 넘었다. 남은 회차: $2"
  fi
}

STEPS_COARSE="5,8,11,17,25,38,56"

# 거친 계단에서 p95가 처음 300ms를 넘은 단계를 찾아 그 아래 단계와의 사이를 4단계로 낸다. 안 넘으면 빈 줄
# (보낸 수 부족은 여기서 보지 않는다 — 생성기 문제라 run_one의 도구 확인이 먼저 멈춘다)
fine_steps() {
  local SUMMARY="$1" PREV=0 RATE P95
  for RATE in ${STEPS_COARSE//,/ }; do
    P95=$(value "$SUMMARY" "chat_delivery_ms{phase:s$RATE}" 'p(95)') || exit 1
    if compare "$P95 > 300"; then
      node -e "const lo=$PREV, hi=$RATE; console.log([1,2,3,4].map(j => +(lo + (hi - lo) * j / 5).toFixed(1)).join(','))"
      return
    fi
    PREV=$RATE
  done
  echo ""
}

# 조기 멈춤(계획에 적힌 규칙): 1회차 p95가 기준의 5배(1,500ms) 이상이면 0(멈춤)
early_stop() {
  local P95
  P95=$(value "$1" 'chat_delivery_ms{phase:measure}' 'p(95)') || exit 1
  compare "$P95 >= 1500"
}

# 판정 회차 하나가 불합격이면 0. k6 종료 코드(99)가 아니라 합격 기준 p95 ≤ 300ms를 summary에서 직접 본다 —
# 기록용으로 건 다른 기준이 깨져도 판정에 섞이지 않게
combo_failed() {
  local P95
  P95=$(value "$1/summary.json" 'chat_delivery_ms{phase:measure}' 'p(95)') || exit 1
  compare "$P95 > 300"
}

# 숫자 비교 하나. 참이면 0, 거짓이면 1. 비교를 못 하면(문법 오류·숫자가 아님) "기준 안"으로 읽지 않고 실행 전체를 멈춘다
compare() {
  local RC=0
  node -e "const r = ($1); if (typeof r !== 'boolean') process.exit(3); process.exit(r ? 10 : 11)" 2>/dev/null || RC=$?
  case "$RC" in
    10) return 0 ;;
    11) return 1 ;;
    *) stop 1 "비교 실패: $1" ;;
  esac
}

# 계단 → 촘촘한 계단 → 판정(조기 멈춤) → 직결 진단. 인자: 단계 초, 촘촘한 단계 초, 판정 조합, 반복 수, 측정 초, 워밍업 초, 예산 쓸지
plan() {
  local STEP_S="$1" FINE_S="$2" COMBOS="$3" REPS="$4" MEASURE="$5" WARMUP="$6" BUDGET="$7"
  RUN_TOTAL=$(( 2 + $(echo $COMBOS | wc -w) * REPS ))
  run_one steps "steps" -e MODE=steps -e CONNS=2000 -e STEPS="$STEPS_COARSE" -e STEP_SECONDS="$STEP_S" -e WARMUP_SECONDS="$WARMUP"
  local FINE
  FINE=$(fine_steps "$ROOT/steps/summary.json")
  if [ -n "$FINE" ]; then
    echo "fine steps: $FINE" | tee -a "$PROGRESS"
    run_one steps-fine "steps-fine($FINE)" -e MODE=steps -e CONNS=2000 -e STEPS="$FINE" -e STEP_SECONDS="$FINE_S" -e WARMUP_SECONDS="$WARMUP"
  else
    RUN_TOTAL=$((RUN_TOTAL - 1))
    echo "fine steps: 건너뜀(거친 계단 56/s까지 p95 300ms를 넘지 않음)" | tee -a "$PROGRESS"
  fi
  local FAILED="" COMBO CONNS RATE R NAME COMBO_FAILED
  for COMBO in $COMBOS; do
    CONNS=${COMBO%x*}; RATE=${COMBO#*x}
    COMBO_FAILED=0
    for R in $(seq 1 "$REPS"); do
      if [ "$BUDGET" = yes ]; then check_budget 61 "target-$COMBO-r$R 부터"; fi
      NAME="target-$CONNS-$RATE-r$R"
      run_one "$NAME" "${COMBO} run$R" -e MODE=target -e CONNS="$CONNS" -e RATE="$RATE" \
        -e MEASURE_SECONDS="$MEASURE" -e WARMUP_SECONDS="$WARMUP"
      # 도구 확인을 통과했으므로 k6 99는 합격 기준(p95) 불합격이다
      if combo_failed "$ROOT/$NAME"; then COMBO_FAILED=1; fi
      if [ "$R" = 1 ] && early_stop "$ROOT/$NAME/summary.json"; then
        echo "early stop: $COMBO" | tee -a "$PROGRESS"
        RUN_TOTAL=$((RUN_TOTAL - REPS + 1))
        break
      fi
    done
    if [ "$COMBO_FAILED" = 1 ]; then FAILED="$FAILED $COMBO"; fi
  done
  echo "failed combos:${FAILED:- 없음}" | tee -a "$PROGRESS"
  RUN_TOTAL=$((RUN_TOTAL + $(echo $FAILED | wc -w)))
  for COMBO in $FAILED; do
    if [ "$BUDGET" = yes ]; then check_budget 78 "direct-$COMBO 부터"; fi
    CONNS=${COMBO%x*}; RATE=${COMBO#*x}
    run_one "direct-$CONNS-$RATE" "${COMBO} direct" -e MODE=target -e TARGET=direct \
      -e CONNS="$CONNS" -e RATE="$RATE" -e MEASURE_SECONDS="$MEASURE" -e WARMUP_SECONDS="$WARMUP"
  done
}

# k6 없이 판정 규칙을 픽스처로 확인한다
selftest() {
  local TMP FINE
  TMP=$(mktemp -d)
  FINE=$(fine_steps "$ROOT/steps-run1/summary.json")
  [ "$FINE" = "12.2,13.4,14.6,15.8" ] || { echo "selftest FAIL: fine_steps=$FINE"; exit 1; }
  echo "ok fine_steps(steps-run1) = $FINE"
  local RC
  # 조건문 안에서는 set -e가 꺼지므로 하위 셸 종료 코드를 따로 받는다
  RC=0; ( fine_steps "$TMP/none.json" ) > /dev/null 2>&1 || RC=$?
  [ "$RC" = 1 ] || { echo "selftest FAIL: 없는 파일 종료 코드 $RC"; exit 1; }
  echo "ok 없는 파일 → 종료 1"
  echo '{"metrics":{"chat_delivery_ms{phase:measure}":{"values":{"p(95)":1600}}}}' > "$TMP/slow.json"
  echo '{"metrics":{"chat_delivery_ms{phase:measure}":{"values":{"p(95)":1499}}}}' > "$TMP/near.json"
  RC=0; ( early_stop "$TMP/slow.json" ) || RC=$?
  [ "$RC" = 0 ] || { echo "selftest FAIL: p95 1600에서 조기 멈춤 안 함($RC)"; exit 1; }
  RC=0; ( early_stop "$TMP/near.json" ) || RC=$?
  [ "$RC" = 1 ] || { echo "selftest FAIL: p95 1499에서 조기 멈춤($RC)"; exit 1; }
  echo "ok early_stop: p95 1600 → 멈춤, 1499 → 계속"
  echo '{"metrics":{}}' > "$TMP/empty.json"
  # 값이 없으면 "계속"(1)이 아니라 멈춤(1, stop)이어야 한다 — 실제 흐름처럼 if 조건 안에서 불러 본다
  RC=0; ( if early_stop "$TMP/empty.json"; then exit 10; else exit 11; fi ) > /dev/null 2>&1 || RC=$?
  [ "$RC" = 1 ] || { echo "selftest FAIL: 값 없는 요약에서 종료 코드 $RC(10=멈춤 판정, 11=계속 판정)"; exit 1; }
  echo "ok 값 없는 요약 → 실행 종료(1)"
  # 리뷰 후 추가: 기록용 기준(clock_step_ms)만 깨져 k6가 99로 끝나도 p95 ≤ 300이면 불합격으로 세지 않는다
  mkdir -p "$TMP/clock-only"
  echo 'k6 exit 99' > "$TMP/clock-only/meta.txt"
  echo '{"metrics":{"chat_delivery_ms{phase:measure}":{"values":{"p(95)":250}}}}' > "$TMP/clock-only/summary.json"
  RC=0; ( combo_failed "$TMP/clock-only" ) || RC=$?
  [ "$RC" = 1 ] || { echo "selftest FAIL: should not count a combo as failed when the only crossed threshold is clock_step_ms (종료 코드 $RC, 0=불합격으로 셈)"; exit 1; }
  echo "ok 기록용 기준만 깨진 회차 → 불합격으로 세지 않음"
  # 비교를 못 하면 "기준 안"(거짓)으로 읽지 않고 실행 전체를 멈춘다
  RC=0; ( if compare "not-a-number > 300"; then exit 10; else exit 11; fi ) > /dev/null 2>&1 || RC=$?
  [ "$RC" = 1 ] || { echo "selftest FAIL: 비교 실패에서 종료 코드 $RC(10=참, 11=거짓으로 읽음)"; exit 1; }
  echo "ok 비교 실패 → 실행 종료(1)"
  rm -rf "$TMP"
  echo "selftest ok"
}

case "${1:-}" in
  selftest)
    selftest
    ;;
  smoke)
    PROGRESS="$ROOT/smoke-progress.log"; RUN_TOTAL=2
    begin smoke
    run_one smoke-target "smoke target" -e MODE=target -e CONNS=50 -e RATE=10 -e SENDERS=20 \
      -e RAMP_SECONDS=10 -e WARMUP_SECONDS=10 -e MEASURE_SECONDS=30
    run_one smoke-steps "smoke steps" -e MODE=steps -e CONNS=50 -e SENDERS=20 -e RAMP_SECONDS=10 \
      -e WARMUP_SECONDS=10 -e STEPS=5,10 -e STEP_SECONDS=20
    # 회차 안의 준비(부하 앞뒤)를 본 측정 회차 중 가장 짧은 부하(판정: 램프 20 + 워밍업 30 + 측정 180초)와 비교한다
    RC=0
    node "$GUARD" prep-ratio --load-seconds 230 "$ROOT/smoke-target/meta.txt" "$ROOT/smoke-steps/meta.txt" \
      2>&1 | tee -a "$PROGRESS" || RC=$?
    if [ "$RC" != 0 ]; then stop 4 "회차 안의 준비가 길다(위 prep-ratio)"; fi
    ;;
  dryrun)
    # main과 같은 흐름, 시간만 줄인다: 단계 15초, 판정 500x10·2000x50 각 1회(측정 130초 — 2분 넘는 회차의 끝부분까지 본다).
    # 2000x50은 불합격 → 직결 진단 경로를 한 번 타게 하려고 넣는다
    ROOT=docs/perf/issue-70/dryrun
    if [ -e "$ROOT" ]; then echo "STOP: $ROOT 가 이미 있다" >&2; exit 1; fi
    mkdir -p "$ROOT"; PROGRESS="$ROOT/progress.log"; : > "$PROGRESS"
    begin dryrun
    plan 15 15 "500x10 2000x50" 1 130 10 no
    ;;
  main)
    if [ -e "$ROOT/progress.log" ]; then echo "STOP: $ROOT/progress.log 가 이미 있다" >&2; exit 1; fi
    mkdir -p "$ROOT"; PROGRESS="$ROOT/progress.log"; : > "$PROGRESS"
    begin main
    # 예산(분): 계단 11 + 판정 50 + 진단 17
    plan 30 60 "500x10 500x50 2000x10 2000x50" 3 180 30 yes
    ;;
  resume-2000x50)
    # main이 2000×50 1회차에서 워밍업 생성기 지연으로 멈춘 뒤(지연 한도를 측정 구간에만 걸도록 바꾼 뒤) 남은 회차만 잇는다.
    # 1회차는 측정 구간 지연이 한도 안이라 유효, p95 546ms로 불합격 — 그래서 직결 진단까지 돈다
    PROGRESS="$ROOT/progress.log"; RUN_NO=12; RUN_TOTAL=15
    begin resume-2000x50
    echo "resume: 2000x50 run2·run3 + direct (run1은 유효·불합격으로 센다)" | tee -a "$PROGRESS"
    for R in 2 3; do
      run_one "target-2000-50-r$R" "2000x50 run$R" -e MODE=target -e CONNS=2000 -e RATE=50 -e MEASURE_SECONDS=180 -e WARMUP_SECONDS=30
    done
    run_one direct-2000-50 "2000x50 direct" -e MODE=target -e TARGET=direct -e CONNS=2000 -e RATE=50       -e MEASURE_SECONDS=180 -e WARMUP_SECONDS=30
    ;;
  direct-2000x50)
    # 2000×50 2회차가 nginx OOM(64MB 한도)으로 연결이 끊겨 서버 쪽 불합격으로 끝난 뒤, 3회차는 생략하고 직결 진단만 돈다
    PROGRESS="$ROOT/progress.log"; RUN_NO=13; RUN_TOTAL=14
    begin direct-2000x50
    echo "direct only: 2000x50 run2는 서버 쪽 결과(nginx OOM)로 불합격, run3 생략" | tee -a "$PROGRESS"
    run_one direct-2000-50 "2000x50 direct" -e MODE=target -e TARGET=direct -e CONNS=2000 -e RATE=50       -e MEASURE_SECONDS=180 -e WARMUP_SECONDS=30
    ;;
  *)
    echo "사용: [CHANNEL=..] perf/chat-run.sh selftest|smoke|dryrun|main" >&2
    exit 2
    ;;
esac
if [ -n "$PROGRESS" ]; then echo "done $(( ($(date +%s) - BUDGET_START) / 60 ))분" | tee -a "$PROGRESS"; fi
