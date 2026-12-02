#!/usr/bin/env bash
# #42 배포 전 구조 확인. 저장소 루트에서 Git Bash로 실행한다.
set -euo pipefail
shopt -s inherit_errexit

PROJECT=live-streaming-perf-viewer
OUT=perf/issue-42/raw
GUARD="${PERF_GUARD:-C:/dev-standards/skills/load-test/scripts/perf-guard.mjs}"
export PROJECT OUT GUARD

compose() { docker compose -p "$PROJECT" -f compose.yml -f perf/compose.viewer.yml "$@"; }

phase() { printf '%s\t%s\n' "$(date -u +%FT%TZ)" "$1" | tee -a "$OUT/progress.tsv"; }

seed() {
  MSYS_NO_PATHCONV=1 compose exec -T oracle sh -ec '
    {
      printf "whenever oserror exit failure\nwhenever sqlerror exit failure\nconnect %s/\"%s\"@FREEPDB1\n" "$APP_USER" "$APP_USER_PASSWORD"
      printf "set heading off\nset feedback off\nset pagesize 0\nset verify off\nset echo off\nset trimout on\n"
      cat
    } | sqlplus -L -s /nolog
  ' < perf/viewer-seed.sql > "$OUT/seed.log" 2>&1
  awk 'NF == 1 && $1 ~ /^[0-9]+$/ { print $1 }' "$OUT/seed.log" > "$OUT/channel-ids.tsv"
  test "$(sort -u "$OUT/channel-ids.tsv" | wc -l)" -eq 1000
  test "$(wc -l < "$OUT/channel-ids.tsv")" -eq 1000
}

collect_logs() {
  local instance=$1 container=$2 start=$3 end=$4 file="$OUT/$1-aggregation.tsv"
  if docker logs --since "$start" --until "$end" --timestamps "$container" 2>&1 | awk '
    { sub(/\r$/, "") }
    /: 시청자 수 집계 / {
      if ($(NF-2) ~ /^sessions=[0-9]+$/ && $(NF-1) ~ /^broadcasts=[0-9]+$/ && $NF ~ /^elapsedMs=[0-9]+$/) {
        split($(NF-2), sessions, "="); split($(NF-1), broadcasts, "="); split($NF, elapsed, "=")
        print $1 "\tsuccess\t" sessions[2] "\t" broadcasts[2] "\t" elapsed[2]
      } else if (/시청자 수 집계 실패/) {
        cause = $(NF-1)
        if (cause !~ /^cause=[A-Za-z0-9_$]+$/) cause = "cause=unavailable"
        failed_elapsed = $NF
        if (failed_elapsed !~ /^elapsedMs=[0-9]+$/) failed_elapsed = "elapsedMs=unavailable"
        print $1 "\taggregation-failure\t" cause "\t" failed_elapsed
      } else {
        print $1 "\tmalformed-aggregation-log"
      }
    }
    /Unexpected error occurred in scheduled task/ { print $1 "\tscheduler-error" }
  ' > "$file.part"; then
    mv "$file.part" "$file"
  else
    rm -f "$file.part"
    phase "$instance 집계 로그 수집 실패"
  fi
}

measure() {
  set -euo pipefail
  shopt -s inherit_errexit

  phase preflight
  docker compose ps > "$OUT/development-compose-ps.txt" 2>&1
  docker compose ls > "$OUT/compose-ls.txt" 2>&1
  NEW_STACK_REASON="이 스택의 전용 Oracle에 1,000개 진행 중 방송을 한 번 적재한다" \
    node "$GUARD" preflight --stage pre-deploy --mode target --budget-min 30 \
    --project "$PROJECT" --prefix live-streaming-perf --out "$OUT/host-before.log"

  phase startup
  compose up -d --build --wait oracle redis mediamtx api-1 api-2 > "$OUT/startup.log" 2>&1
  local api1 api2
  api1=$(compose ps -q api-1)
  api2=$(compose ps -q api-2)
  [[ -n "$api1" && -n "$api2" ]]
  compose ps oracle redis mediamtx api-1 api-2 > "$OUT/measurement-compose-ps.txt"
  {
    printf 'commit %s\n' "$(git rev-parse HEAD)"
    printf 'app_source_changes\n'
    git status --porcelain -- backend/ compose.yml
    printf 'node '; node --version
    printf 'docker_server '; docker version --format '{{.Server.Version}}'
    printf 'compose '; docker compose version --short
    compose images oracle redis mediamtx api-1 api-2
    printf 'script_sha256\n'
    sha256sum perf/compose.viewer.yml perf/viewer-*.mjs perf/viewer-memory.lua perf/viewer-run.sh perf/viewer-seed.sql
  } > "$OUT/meta.txt"

  phase seed
  seed
  local started ended observe_until
  started=$(MSYS_NO_PATHCONV=1 compose exec -T mediamtx node --input-type=module -e '
    import { readFileSync, renameSync, writeFileSync } from "node:fs"
    writeFileSync("/tmp/viewer-channels.pending", readFileSync(0))
    renameSync("/tmp/viewer-channels.pending", "/tmp/viewer-channels")
    process.stdout.write(new Date().toISOString())
  ' < "$OUT/channel-ids.tsv")
  printf 'observation_start %s\n' "$started" >> "$OUT/meta.txt"
  phase observation
  observe_until=$((SECONDS + 180))
  while (( SECONDS < observe_until )); do sleep 5; done
  ended=$(compose exec -T mediamtx node -p 'new Date().toISOString()')
  printf 'observation_end %s\n' "$ended" >> "$OUT/meta.txt"

  phase collection
  local lua
  lua=$(<perf/viewer-memory.lua)
  if MSYS_NO_PATHCONV=1 compose exec -T redis redis-cli -e --json EVAL_RO "$lua" 0 > "$OUT/redis-memory.json.part"; then
    mv "$OUT/redis-memory.json.part" "$OUT/redis-memory.json"
  else
    rm -f "$OUT/redis-memory.json.part"
    phase 'Redis 메모리 수집 실패'
  fi
  # 컷오프 전에 시작한 집계는 완료될 때 로그가 남는다. Redis 표본은 컷오프 직후의 값을 유지한다.
  sleep 10
  local collect_until
  collect_until=$(compose exec -T mediamtx node -p 'new Date().toISOString()')
  printf 'log_collection_end %s\n' "$collect_until" >> "$OUT/meta.txt"
  collect_logs api-1 "$api1" "$started" "$collect_until"
  collect_logs api-2 "$api2" "$started" "$collect_until"
  phase verdict
  node perf/viewer-report.mjs "$OUT" | tee "$OUT/result.json"
}

mkdir -p "$OUT"
if [[ -e "$OUT/progress.tsv" ]]; then
  echo "이미 실행 기록이 있습니다. $OUT/progress.tsv" >&2
  exit 2
fi

phase start
remaining=$((2700 - SECONDS))
rc=0
export -f compose phase seed collect_logs measure
timeout --signal=KILL "${remaining}s" bash -c measure || rc=$?
if (( rc == 124 || rc == 137 )); then
  phase '누적 45분 한도로 관측 중단. 집계 로그와 Redis 메모리의 미수집 여부를 아래 결과에서 확인한다.'
  timeout 20s docker compose -p "$PROJECT" -f compose.yml -f perf/compose.viewer.yml stop api-1 api-2 \
    > "$OUT/stop-after-timeout.log" 2>&1 || true
fi
if [[ ! -s "$OUT/result.json" ]]; then
  phase "판정까지 완료하지 못함. 종료 코드 $rc. 직전 단계의 로그에서 원인을 확인한다."
  node perf/viewer-report.mjs "$OUT" | tee "$OUT/result.json" || true
  if (( rc != 124 && rc != 137 )); then rc=2; fi
fi
phase "end exit=$rc"
exit "$rc"
