#!/usr/bin/env bash
# #116 배포 전 구조 확인. 저장소 루트에서 Git Bash로 실행한다.
# bash perf/thumbnail-run.sh smoke
# bash perf/thumbnail-run.sh target
# 구조 결함 수정 뒤에만: bash perf/thumbnail-run.sh compare after
# 독립된 새 계획은 THUMBNAIL_RUN_ID를 바꾸고 이후 회차에도 같은 값을 쓴다.
set -euo pipefail
shopt -s inherit_errexit
umask 077

MODE="${1:?smoke|target|compare}"
LABEL="${2:-$MODE}"
RUN_ID="${THUMBNAIL_RUN_ID:-local}"
[[ "$RUN_ID" =~ ^[a-z0-9][a-z0-9-]{0,30}$ ]] || { echo "측정 이름 형식이 올바르지 않습니다." >&2; exit 2; }
PROJECT="live-streaming-perf-thumbnail-$RUN_ID"
PREFIX=live-streaming-perf
ROOT="perf/issue-116/runs/$RUN_ID"
RUNTIME="perf/.secrets/issue-116/$RUN_ID"
BUDGET_MIN=30
TARGET_SECONDS=600
GUARD="${PERF_GUARD:-C:/tdd-harness/skills/load-test/scripts/perf-guard.mjs}"
HTTP_PORT="${THUMBNAIL_HTTP_PORT:-18000}"
BASE="http://localhost:$HTTP_PORT"
OUT="$ROOT/$LABEL"

compose() { MSYS_NO_PATHCONV=1 docker compose -p "$PROJECT" -f compose.yml -f "$RUNTIME/compose.yml" "$@"; }
now() { date -u +%FT%T.%3NZ; }
phase() { printf '%s\t%s\n' "$(now)" "$1" | tee -a "$OUT/progress.tsv"; }

case "$MODE" in
  smoke) DURATION=30; EXPECTED=3; [[ "$LABEL" == smoke ]] ;;
  target) DURATION=$TARGET_SECONDS; EXPECTED=23; [[ "$LABEL" == target ]] ;;
  compare) DURATION=$TARGET_SECONDS; EXPECTED=23; [[ "$LABEL" == after ]] ;;
  *) echo "모드는 smoke|target|compare 입니다." >&2; exit 2 ;;
esac

write_overlay() {
  cat > "$RUNTIME/compose.yml" <<YAML
services:
  oracle:
    ports: !reset []
  redis:
    ports: !reset []
    # 회차마다 빈 Redis로 시작한다. 볼륨을 쓰면 앞 회차의 값이 남는다
    volumes: !reset []
  mediamtx:
    ports: !reset []
  api-1:
    environment:
      APP_ALLOWED_ORIGINS: $BASE
  api-2:
    environment:
      APP_ALLOWED_ORIGINS: $BASE
  nginx:
    image: ${PROJECT}-nginx:local
    ports: !override ["127.0.0.1:$HTTP_PORT:80"]
  demo:
    volumes: !override ["./$RUNTIME/demo:/demo"]
  publisher:
    image: bluenviron/mediamtx:1.21.4-ffmpeg
    profiles: [demo]
    entrypoint: ["/bin/sh", "/demo/simulator.sh"]
    volumes: ["./$RUNTIME/publisher:/demo"]
    depends_on: [mediamtx]
networks:
  default:
    ipam: !reset {}
YAML
}

prepare_stack() {
  if [[ -e "$RUNTIME/port" ]]; then
    [[ -n "${RERUN_REASON:-}" && "$(<"$RUNTIME/port")" == "$HTTP_PORT" &&
       -f "$ROOT/smoke-preparation-failed/meta.txt" ]] || return 2
    if grep -q '^load_start ' "$ROOT/smoke-preparation-failed/meta.txt"; then return 2; fi
    phase reuse-preparation-stack
  else
    if curl -sS --max-time 2 -o /dev/null "$BASE/"; then
      echo "기존 서비스가 $BASE 에 응답합니다. 측정 스택을 시작하지 않습니다." >&2
      return 2
    fi
    mkdir -p "$RUNTIME/demo" "$RUNTIME/publisher"
    write_overlay
    printf '%s\n' "$HTTP_PORT" > "$RUNTIME/port"
    phase startup
    compose up -d --build --wait oracle redis mediamtx api-1 api-2 nginx > "$OUT/startup.log" 2>&1
  fi
  local until=$((SECONDS + 120))
  until curl -fsS --max-time 2 -o /dev/null "$BASE/api/actuator/health"; do
    (( SECONDS < until )) || return 2
    sleep 2
  done

  phase prepare-channels
  cp demo/setup.mjs demo/simulator.sh "$RUNTIME/demo/"
  cp demo/simulator.sh "$RUNTIME/publisher/"
  # 실제 공개 API로 채널을 준비하되 nginx의 IP당 초당 10건 제한 안에서 보낸다.
  DEMO_BASE_URL="$BASE" node --env-file=.env --input-type=module - "$RUNTIME/demo/setup.mjs" 23 > "$OUT/setup.log" 2>&1 <<'JS'
import { pathToFileURL } from 'node:url'
const [script, count] = process.argv.slice(2)
const send = globalThis.fetch
let next = 0
globalThis.fetch = async (...args) => {
  await new Promise((resolve) => setTimeout(resolve, Math.max(0, next - performance.now())))
  next = performance.now() + 150
  return send(...args)
}
process.argv = [process.execPath, script, count]
await import(pathToFileURL(script))
JS
  awk 'NF == 2 && $1 ~ /^[1-9][0-9]*$/ {print $1}' "$RUNTIME/demo/streams.txt" > "$ROOT/channel-ids.txt"
  [[ $(sort -u "$ROOT/channel-ids.txt" | wc -l) -eq 23 ]]
  tail -n +4 "$RUNTIME/demo/streams.txt" > "$RUNTIME/publisher/streams.txt"
  head -n 3 "$RUNTIME/demo/streams.txt" > "$RUNTIME/demo/streams-first.txt"
  # 기존 시뮬레이터로 데모 영상만 한 번 준비한다. 빈 입력이라 이때는 송출이 없다.
  : > "$RUNTIME/demo/streams.txt"
  compose --profile demo run --rm --no-deps demo > "$OUT/demo-video.log" 2>&1
  mv "$RUNTIME/demo/streams-first.txt" "$RUNTIME/demo/streams.txt"

  phase prepare-video
  compose --profile demo run --rm --no-deps --entrypoint ffmpeg publisher -nostdin -hide_banner -loglevel error -y \
    -f lavfi -i testsrc2=size=1920x1080:rate=30 -t 30 -c:v libx264 -threads 2 -pix_fmt yuv420p -preset veryfast \
    -g 60 -keyint_min 60 -sc_threshold 0 -b:v 6M -minrate 6M -maxrate 6M -bufsize 12M \
    -x264-params nal-hrd=cbr /demo/video.mp4 > "$OUT/video.log" 2>&1
}

live_channels() {
  node --input-type=module - "$BASE" "$EXPECTED" "$ROOT/channel-ids.txt" <<'JS'
import { readFileSync } from 'node:fs'
const [base, count, filename] = process.argv.slice(2)
const ids = readFileSync(filename, 'utf8').trim().split(/\s+/).slice(0, Number(count))
const found = new Set()
const deadline = Date.now() + 20_000
while (Date.now() < deadline) {
  const first = await fetch(base + '/api/broadcasts', { signal: AbortSignal.timeout(2000) })
  if (!first.ok) process.exit(2)
  const page = await first.json()
  found.clear()
  for (const row of page.items) found.add(String(row.channelId))
  if (page.hasMore) {
    const query = new URLSearchParams({ offset: '20' })
    if (page.snapshot != null) query.set('snapshot', String(page.snapshot))
    const second = await fetch(base + '/api/broadcasts?' + query, { signal: AbortSignal.timeout(2000) })
    if (!second.ok) process.exit(2)
    for (const row of (await second.json()).items) found.add(String(row.channelId))
  }
  if (found.size === ids.length && ids.every((id) => found.has(id))) process.exit(0)
  await new Promise((resolve) => setTimeout(resolve, 1000))
}
console.error('예상한 송출 채널 수:', ids.length, '관측:', found.size)
process.exit(2)
JS
}

count_ffmpeg() {
  docker top "$1" -eo pid,comm | awk '{sub(/\r$/, "")} NR==1 && ($1!="PID" || $2!="COMMAND") {invalid=1} $2=="ffmpeg" {count++}
    END {if (NR<2 || invalid) exit 2; print count+0}'
}

sample_processes() {
  local start_ms=$1 api1=$2 api2=$3 sample expected actual count1 count2 missing=0
  printf 'time_utc\tapi_1\tapi_2\ttotal\n'
  printf 'sample\texpected_epoch_ms\tobserved_epoch_ms\treason\n' > "$OUT/process-gaps.tsv"
  for ((sample=0; sample<DURATION; sample++)); do
    expected=$((start_ms + sample * 1000))
    actual=$(date +%s%3N)
    if (( actual < expected )); then
      sleep "$(awk -v ms="$((expected - actual))" 'BEGIN {printf "%.3f", ms/1000}')"
      actual=$(date +%s%3N)
    fi
    if (( actual >= expected + 1000 )); then
      printf '%s\t%s\t%s\tlate_start\n' "$sample" "$expected" "$actual" >> "$OUT/process-gaps.tsv"
      missing=1
      continue
    fi
    if ! count1=$(count_ffmpeg "$api1") || ! count2=$(count_ffmpeg "$api2"); then
      printf '%s\t%s\t%s\tquery_failed\n' "$sample" "$expected" "$(date +%s%3N)" >> "$OUT/process-gaps.tsv"
      missing=1
      continue
    fi
    actual=$(date +%s%3N)
    if (( actual >= expected + 1000 )); then
      printf '%s\t%s\t%s\tlate_result\n' "$sample" "$expected" "$actual" >> "$OUT/process-gaps.tsv"
      missing=1
      continue
    fi
    printf '%s\t%s\t%s\t%s\n' "$(now)" "$count1" "$count2" "$((count1 + count2))"
  done
  (( missing == 0 )) || return 2
}

sample_resources() {
  local until=$((SECONDS + DURATION))
  printf 'time_utc\tcontainer\tcpu\tmemory\n'
  while (( SECONDS < until )); do
    local data time
    time=$(now)
    data=$(docker stats --no-stream --format '{{.Name}}\t{{.CPUPerc}}\t{{.MemUsage}}' "$@")
    [[ $(grep -c . <<< "$data") -eq 3 ]]
    printf '%s\n' "$data" | awk -v time="$time" 'NF { print time "\t" $0 }'
    sleep 3
  done
}

collect_rounds() {
  local label=$1 container=$2 started=$3 ended=$4
  docker logs --since "$started" --until "$ended" --timestamps "$container" 2>&1 | awk -v label="$label" '
    {sub(/\r$/, "")}
    /썸네일 회차 targets=[0-9]+ successes=[0-9]+ failures=[0-9]+ elapsedMs=[0-9]+/ {
      for (i=NF-3; i<=NF; i++) { split($i, a, "="); values[i-NF+4]=a[2] }
      print $1 "\t" label "\t" values[1] "\t" values[2] "\t" values[3] "\t" values[4]
    }
    /썸네일 회차 실패/ { error=1 }
    END { if (error) exit 2 }
  '
}

check_smoke() {
  printf 'channel\thttp\tcache_control\n' > "$OUT/http.tsv"
  while read -r id; do
    local response code cache
    response=$(curl -fsS --max-time 5 -D - -o /dev/null "$BASE/thumbnails/live/$id.jpg") || return 2
    code=$(awk 'NR==1 { print $2 }' <<< "$response")
    cache=$(awk 'tolower($1)=="cache-control:" { sub(/\r$/, "", $2); print $2 }' <<< "$response")
    printf '%s\t%s\t%s\n' "$id" "$code" "$cache" >> "$OUT/http.tsv"
    [[ "$code" == 200 && "$cache" == no-cache ]] || return 2
  done < <(head -n 3 "$ROOT/channel-ids.txt")
}

sample_cost() {
  local id
  id=$(sed -n '4p' "$ROOT/channel-ids.txt")
  compose exec -T api-1 bash -ec '
    TIMEFORMAT="%U,%S,%R"
    for i in 1 2 3 4 5; do
      time timeout --kill-after=1s 10s ffmpeg -nostdin -hide_banner -loglevel error -y \
        -i "rtmp://mediamtx:1935/live/$1" -frames:v 1 -vf scale=640:-2 -q:v 5 -update 1 /tmp/thumbnail-cost.jpg
    done
    rm -f /tmp/thumbnail-cost.jpg
  ' _ "$id" > "$OUT/frame-cpu.csv" 2>&1
}

measure() {
  local cap_end=$1 api1 api2 media start_ms end_ms start stop round_start stats_pid rc=0 validity=0
  if [[ "$MODE" == smoke ]]; then
    local invalid_sampling="$ROOT/smoke-process-sampling-failed"
    if [[ -f "$invalid_sampling/http-after-sample-failure.tsv" ]]; then
      [[ -n "${RERUN_REASON:-}" && "$(<"$RUNTIME/port")" == "$HTTP_PORT" ]] || return 2
      round_start=$(awk '$1=="started" {print $2}' "$invalid_sampling/meta.txt")
      [[ -n "$round_start" ]]
      printf 'started %s\n' "$(now)" >> "$OUT/meta.txt"
      phase resume-smoke-sampling
    else
      prepare_stack
      printf 'started %s\n' "$(now)" >> "$OUT/meta.txt"
      round_start=$(now)
      compose --profile demo up -d demo > "$OUT/demo-start.log" 2>&1
    fi
  else
    [[ "$(<"$RUNTIME/port")" == "$HTTP_PORT" && -s "$ROOT/smoke/http.tsv" &&
       "$(tail -n 1 "$ROOT/smoke/progress.tsv")" == *$'\tend exit=0' ]]
    printf 'started %s\n' "$(now)" >> "$OUT/meta.txt"
    phase start-target-publishers
    if [[ "$MODE" == compare ]]; then
      awk '$1=="max_ffmpeg" && $2>4 || $1=="max_elapsed_ms" && $2>60000 { failed=1 }
           END { exit !failed }' "$ROOT/target/verdict.txt"
      sed -n '4,23p' "$ROOT/channel-ids.txt" | compose exec -T api-1 sh -ec '
        while read -r id; do rm -f "/thumbnails/live/$id.jpg"; done
      '
      compose up -d --build --no-deps api-1 api-2 > "$OUT/rebuild.log" 2>&1
    fi
    compose --profile demo up -d publisher > "$OUT/publisher-start.log" 2>&1
  fi
  live_channels
  api1=$(compose ps -q api-1)
  api2=$(compose ps -q api-2)
  media=$(compose ps -q mediamtx)
  [[ -n "$api1" && -n "$api2" && -n "$media" ]]
  (( $(date +%s) + DURATION < cap_end )) || { echo "예산 안에 전체 관측 구간을 확보할 수 없습니다." >&2; return 2; }

  phase collect
  start_ms=$(date +%s%3N)
  end_ms=$((start_ms + DURATION * 1000))
  start=$(date -u -d "@${start_ms:0:-3}.${start_ms: -3}" +%FT%T.%3NZ)
  stop=$(date -u -d "@${end_ms:0:-3}.${end_ms: -3}" +%FT%T.%3NZ)
  round_start="${round_start:-$start}"
  printf 'load_start %s\n' "$start" >> "$OUT/meta.txt"
  sample_resources "$api1" "$api2" "$media" > "$OUT/resources.tsv" &
  stats_pid=$!
  sample_processes "$start_ms" "$api1" "$api2" > "$OUT/processes.tsv" || validity=2
  wait "$stats_pid" || validity=2
  printf 'load_end %s\n' "$stop" >> "$OUT/meta.txt"
  [[ $(wc -l < "$OUT/processes.tsv") -eq $((DURATION + 1)) && $(wc -l < "$OUT/resources.tsv") -gt 3 ]] || validity=2
  {
    printf 'time_utc\tapi\ttargets\tsuccesses\tfailures\telapsed_ms\n'
    collect_rounds api-1 "$api1" "$round_start" "$stop" || validity=2
    collect_rounds api-2 "$api2" "$round_start" "$stop" || validity=2
  } > "$OUT/rounds.tsv"
  [[ $(wc -l < "$OUT/rounds.tsv") -gt 1 ]] || validity=2
  live_channels || validity=2

  if [[ "$MODE" == smoke ]]; then
    check_smoke || validity=2
  else
    awk -F '\t' 'NR > 1 && $4 > max { max=$4 } END { print "max_ffmpeg", max+0; exit max>4 ? 99 : 0 }' \
      "$OUT/processes.tsv" > "$OUT/verdict.txt" || rc=$?
    awk -F '\t' 'NR > 1 && $6 > max { max=$6 } END { print "max_elapsed_ms", max+0; exit max>60000 ? 99 : 0 }' \
      "$OUT/rounds.tsv" >> "$OUT/verdict.txt" || rc=$?
    phase frame-cost
    sample_cost || validity=2
    [[ $(wc -l < "$OUT/frame-cpu.csv") -eq 5 ]] || validity=2
  fi
  printf 'ended %s\n' "$(now)" >> "$OUT/meta.txt"
  (( validity == 0 )) || return "$validity"
  return "$rc"
}

main() {
  mkdir -p "$ROOT"
  if [[ "$MODE" == smoke && ! -e "$ROOT/plan-start.txt" ]]; then date +%s > "$ROOT/plan-start.txt"; fi
  local plan_start elapsed budget_end rc=0
  plan_start=$(<"$ROOT/plan-start.txt")
  budget_end=$((plan_start + BUDGET_MIN * 60))
  elapsed=$(($(date +%s) - plan_start))
  if (( elapsed + DURATION >= BUDGET_MIN * 60 )); then
    echo "누적 예산으로 이 회차를 시작할 수 없습니다." >&2
    return 2
  fi
  mkdir "$OUT"
  NEW_STACK_REASON="개발 스택을 유지하고 전용 Oracle·썸네일 볼륨과 데모 송출 채널을 사용한다" \
    node "$GUARD" preflight --stage pre-deploy --mode "$MODE" --budget-min "$BUDGET_MIN" \
      --project "$PROJECT" --prefix "$PREFIX" --out "$ROOT/host-before-$LABEL.txt"
  {
    echo "mode $MODE"
    echo "label $LABEL"
    echo "commit $(git rev-parse HEAD)"
    echo "dirty_files $(git status --porcelain -- backend frontend/src compose.yml infra/nginx perf/thumbnail-run.sh | wc -l)"
    echo "script_sha256 $(sha256sum perf/thumbnail-run.sh | cut -d' ' -f1)"
    echo "stack_or_round_start $(now)"
    echo "http_port $HTTP_PORT"
    echo "docker_server $(docker version --format '{{.Server.Version}}')"
    echo "compose $(docker compose version --short)"
    echo "node $(node --version)"
  } > "$OUT/meta.txt"

  export MODE LABEL PROJECT PREFIX ROOT RUNTIME BUDGET_MIN TARGET_SECONDS GUARD HTTP_PORT BASE OUT DURATION EXPECTED
  export -f compose now phase write_overlay prepare_stack live_channels count_ffmpeg sample_processes \
    sample_resources collect_rounds check_smoke sample_cost measure
  local remaining=$((budget_end - $(date +%s)))
  (( remaining > 0 )) || return 2
  timeout --kill-after=5s "${remaining}s" bash -euo pipefail -c 'shopt -s inherit_errexit; measure "$1"' _ "$budget_end" || rc=$?
  if (( rc == 124 || rc == 137 )); then
    phase '누적 30분 예산으로 중단'
    if [[ -f "$RUNTIME/compose.yml" ]]; then
      local hard_remaining=$((plan_start + 45 * 60 - $(date +%s)))
      if (( hard_remaining > 0 )); then
        (( hard_remaining > 20 )) && hard_remaining=20
        timeout "${hard_remaining}s" bash -c 'compose down --timeout 5' > "$OUT/cleanup.log" 2>&1 || true
      fi
    fi
  fi
  if [[ "$MODE" == smoke && "$rc" == 0 ]]; then
    node "$GUARD" prep-ratio --load-seconds "$TARGET_SECONDS" "$OUT/meta.txt" || rc=$?
  fi
  phase "end exit=$rc"
  return "$rc"
}

main
