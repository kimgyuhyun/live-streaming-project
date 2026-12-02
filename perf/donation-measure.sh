#!/usr/bin/env bash
# 후원 전후 비교 측정 계획(#97)을 무인으로 돈다. 회차마다 perf/donation-run.sh를 부른다. 저장소 루트에서:
#   ISSUE=97 perf/donation-measure.sh start                       계획 시작 시각을 남긴다(스택 기동 전에 한 번. 다시 불러도 그대로)
#   ISSUE=97 CHANNEL=3 APP_REV=0de1f83 SQL_REV=0de1f83 perf/donation-measure.sh baseline   슬롯 없는 기준선
#   ISSUE=97 CHANNEL=3 perf/donation-measure.sh slots              슬롯 적용본. 판정이 기준선과 달라지면 계단까지 돈다
# PERF_PROJECT·APP_REV·SQL_REV는 donation-run.sh로 그대로 넘어간다. 결과는 docs/perf/issue-$ISSUE/<단계>/<회차>/
# 진행 로그: docs/perf/issue-$ISSUE/progress.log (회차마다 한 줄, 멈추면 그 이유)
# 이어서 돌기: 같은 단계를 다시 부르면 이미 끝난 유효 회차는 그대로 쓰고, 남은 회차와 무효 회차만 돈다(폴더는 덮어쓰지 않는다)
# 예산: 계획 전체 누적(BUDGET_MIN, 기본 170분 = 계획 최대 113분 × 1.5). 시작 시각은 plan-start에서 읽는다(새로 잡지 않는다)
# 회차 판정(측정 전에 정한 k6 thresholds 그대로):
#   측정 유효 = dropped_iterations{scenario:target} 0. 0이 아니면 "무효(dropped n/목표)" — 제품 판정에 쓰지 않고(판정 보류)
#     같은 회차를 새 폴더(r1b, r1c)로 다시 잰다. 한 회차에 두 번까지. 그래도 무효면 그 조합은 hold(판정 보류)
#   유효 회차에서 k6 99 = p95·예상 밖 실패 기준 미달 → 그 조합 fail. 3회 모두 유효·k6 0이면 pass
# 조기 멈춤(판정 조합, 1회차): dropped가 목표 요청의 10%를 넘거나(포화) p95가 1,500ms(기준의 5배) 이상이면
#   남은 반복을 건너뛰고 "불합격(조기 멈춤)" = fail-early
# 종료 코드: 0 계획대로 끝남. donation-run.sh의 도구 실패 코드(10 대조 불일치, 11 잠금 표본, 12 k6 비정상, 13 폴더 있음)는
#   그대로 돌려준다. 20 예산 초과, 21 요약 값을 못 읽음, 22 사용법·준비 오류
set -euo pipefail
shopt -s inherit_errexit
: "${ISSUE:?ISSUE(결과 폴더 번호)가 필요하다}"
PHASE="${1:?start|baseline|slots}"
BUDGET_MIN="${BUDGET_MIN:-170}"
BASE="docs/perf/issue-$ISSUE"
LOG="$BASE/progress.log"
mkdir -p "$BASE"

log() { echo "$(date -u +%FT%TZ) $*" | tee -a "$LOG"; }
trap 'code=$?; [ $code -ne 0 ] && log "STOP $PHASE exit=$code line=$LINENO"' EXIT

if [ "$PHASE" = start ]; then
  [ -f "$BASE/plan-start" ] || date +%s > "$BASE/plan-start"
  log "PLAN-START $(date -u -d "@$(cat "$BASE/plan-start")" +%FT%TZ) budget=${BUDGET_MIN}분"
  exit 0
fi
[ -f "$BASE/plan-start" ] || { echo "먼저 start로 계획 시작 시각을 남긴다" >&2; exit 22; }
: "${CHANNEL:?CHANNEL(방송 중 채널 ID)이 필요하다}"
PLAN_START=$(cat "$BASE/plan-start")
ROOT="$BASE/$PHASE"

# summary.json에서 값 하나. 못 읽으면 21로 멈춘다(빈 값으로 분기하지 않는다)
metric() {
  node -e '
    const s = require(require("path").resolve(process.argv[1]));
    const m = s.metrics[process.argv[2]];
    const v = m && (m.values || m)[process.argv[3]];
    if (v === undefined || v === null) { console.error("no " + process.argv[2] + " " + process.argv[3]); process.exit(1) }
    console.log(v)' "$1" "$2" "$3" || { log "STOP 요약 값을 못 읽음 $1 $2 $3"; exit 21; }
}

# 끝난 회차의 k6 종료 코드(meta). 없으면 빈 값
k6_exit_of() { sed -nE 's/^k6 exit ([0-9]+)$/\1/p' "$ROOT/$1/meta.txt" 2>/dev/null | tail -1; }

# 이어서 돌 때 다시 써도 되는 회차: k6 종료 코드가 있고, 원장 대조 어긋남 0, 잠금 표본 실패가 없다.
# donation-run.sh는 대조 불일치(10)·잠금 표본 실패(11)로 끝나도 k6 종료 코드를 meta에 남기므로 그것만 보면 안 된다
reusable() {
  local meta="$ROOT/$1/meta.txt"
  [ -n "$(k6_exit_of "$1")" ] && grep -qx 'mismatched 0' "$meta" && ! grep -q '^lock_sample_failed' "$meta"
}

# 회차 하나. RUN_EXIT에 k6 종료 코드(0 또는 99). 도구 실패면 그 코드로 실행기를 끝낸다
run() {
  local name="$1"; shift
  local elapsed=$(( ($(date +%s) - PLAN_START) / 60 ))
  if [ "$elapsed" -ge "$BUDGET_MIN" ]; then log "STOP 예산 초과 누적 ${elapsed}분 >= ${BUDGET_MIN}분, 다음 회차 $PHASE/$name"; exit 20; fi
  log "START $PHASE/$name $* (누적 ${elapsed}분)"
  local code=0
  ISSUE="$ISSUE/$PHASE" CHANNEL="$CHANNEL" perf/donation-run.sh "$name" load "$@" > /dev/null 2>&1 || code=$?
  if [ "$code" != 0 ] && [ "$code" != 99 ]; then log "STOP $PHASE/$name donation-run exit=$code"; exit "$code"; fi
  RUN_EXIT=$code
}

# 판정 조합: 유효 회차 3개(무효면 같은 회차를 두 번까지 다시), 1회차 조기 멈춤. 판정을 $ROOT/verdicts에 남긴다
target() {
  local rate="$1" verdict=pass
  local planned=$(( rate * 180 ))
  local r
  for r in 1 2 3; do
    local valid=no suffix name
    for suffix in "" b c; do
      name="target-$rate-r$r$suffix"
      if reusable "$name"; then
        RUN_EXIT=$(k6_exit_of "$name")
        log "REUSE $PHASE/$name k6=$RUN_EXIT"
      else
        run "$name" -e MODE=target -e "RATE=$rate"
      fi
      local p95 dropped
      p95=$(metric "$ROOT/$name/summary.json" 'http_req_duration{scenario:target}' 'p(95)')
      dropped=$(metric "$ROOT/$name/summary.json" 'dropped_iterations{scenario:target}' count)
      dropped=${dropped%.*}
      if [ "$r" = 1 ] && node -e '
          const [planned, dropped, p95] = process.argv.slice(1).map(Number);
          process.exit(dropped > planned * 0.1 || p95 >= 1500 ? 0 : 1)' "$planned" "$dropped" "$p95"; then
        log "RESULT $PHASE/$name k6=$RUN_EXIT p95=$p95 sent=$(( planned - dropped ))/$planned"
        log "EARLY-STOP $PHASE/target-$rate 불합격(조기 멈춤)"
        echo "target-$rate fail-early" >> "$ROOT/verdicts"
        log "VERDICT $PHASE/target-$rate fail-early"
        return
      fi
      if [ "$dropped" = 0 ]; then
        log "RESULT $PHASE/$name valid k6=$RUN_EXIT p95=$p95 sent=$planned/$planned"
        [ "$RUN_EXIT" = 0 ] || verdict=fail
        valid=yes
        break
      fi
      log "RESULT $PHASE/$name invalid(dropped $dropped/$planned) k6=$RUN_EXIT p95=$p95 — 판정 보류, 다시 잰다"
    done
    if [ "$valid" = no ]; then
      log "HOLD $PHASE/target-$rate r$r 세 번 모두 무효"
      [ "$verdict" = fail ] || verdict=hold
    fi
  done
  echo "target-$rate $verdict" >> "$ROOT/verdicts"
  log "VERDICT $PHASE/target-$rate $verdict"
}

steps() {
  local name="$1" values="$2"
  if reusable "$name"; then
    RUN_EXIT=$(k6_exit_of "$name"); log "REUSE $PHASE/$name k6=$RUN_EXIT"
  else
    run "$name" -e MODE=steps -e "STEPS=$values"
  fi
  local v
  for v in ${values//,/ }; do
    log "RESULT $PHASE/$name s$v k6=$RUN_EXIT p95=$(metric "$ROOT/$name/summary.json" "http_req_duration{scenario:s$v}" 'p(95)')"
  done
}

# 마지막 판정 줄(이어서 돈 경우 뒤의 것이 이번 판정)
verdict_of() { awk -v k="$2" '$1 == k { v = $2 } END { sub(/-early$/, "", v); print v }' "$BASE/$1/verdicts"; }

case "$PHASE" in
  baseline|slots) ;;
  *) echo "start|baseline|slots" >&2; exit 22 ;;
esac
mkdir -p "$ROOT"
log "PHASE $PHASE channel=$CHANNEL app=${APP_REV:-$(git rev-parse --short HEAD)} worktree_changes=$(git status --porcelain | wc -l)"
if reusable smoke; then
  log "REUSE $PHASE/smoke k6=$(k6_exit_of smoke) (판정 안 함)"
else
  run smoke -e MODE=target -e RATE=100
  log "RESULT $PHASE/smoke k6=$RUN_EXIT (판정 안 함)"
fi
echo "# $(date -u +%FT%TZ) 판정(뒤의 줄이 이번 판정)" >> "$ROOT/verdicts"
target 100
target 500

# 계단은 조건부: 슬롯 적용본의 판정이 기준선과 다를 때만, #81과 같은 단계 값·순서로(500~900 → 200~400 → 120~180)
if [ "$PHASE" = slots ]; then
  [ -f "$BASE/baseline/verdicts" ] || { log "STOP 기준선 판정이 없다"; exit 21; }
  changed=no
  for k in target-100 target-500; do
    [ "$(verdict_of baseline "$k")" = "$(verdict_of slots "$k")" ] || changed=yes
  done
  log "VERDICT-CHANGED $changed"
  if [ "$changed" = yes ]; then
    steps steps 500,600,700,800,900
    steps steps-down 200,300,400
    steps steps-fine 120,140,160,180
  fi
fi
log "END $PHASE 누적 $(( ($(date +%s) - PLAN_START) / 60 ))분"
