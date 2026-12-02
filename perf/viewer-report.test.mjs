import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { test } from 'node:test'

const start = Date.parse('2026-12-03T00:00:00.000Z')
const at = seconds => new Date(start + seconds * 1_000).toISOString()
const root = resolve(tmpdir())

function fixture(t, rounds, snapshotCount) {
  const directory = mkdtempSync(join(root, 'viewer-report-'))
  t.after(() => {
    assert.equal(dirname(directory), root)
    rmSync(directory, { recursive: true, force: true })
  })
  const rows = Array.from({ length: snapshotCount }, (_, index) => [String(index + 1), 50_000, 50_000])
  writeFileSync(join(directory, 'redis-memory.json'), JSON.stringify([[String(start / 1_000 + 180), '0'], 10_000_000, rows]))
  writeFileSync(join(directory, 'meta.txt'), `observation_start ${at(0)}\nobservation_end ${at(180)}\n`)
  writeFileSync(join(directory, 'api-1-aggregation.tsv'), rounds.map(([seconds, duration]) => `${at(seconds)}\tsuccess\t10000\t1000\t${duration}\n`).join(''))
  writeFileSync(join(directory, 'api-2-aggregation.tsv'), '')
  return directory
}

test('should reject the aggregation result when a six-second round starts one second before the observation cutoff and its completion is released five seconds after the cutoff', t => {
  const rounds = Array.from({ length: 35 }, (_, index) => [(index + 1) * 5, 100])
  rounds.push([185, 6_000])
  assert.equal(at(rounds.at(-1)[0] - rounds.at(-1)[1] / 1_000), at(179))
  assert.equal(at(rounds.at(-1)[0]), at(185))
  const directory = fixture(t, [], 24)
  writeFileSync(join(directory, 'docker.log'), rounds.map(([seconds, duration]) =>
    `${at(seconds)} INFO ViewerCounter : 시청자 수 집계 sessions=10000 broadcasts=1000 elapsedMs=${duration}\n`).join(''))

  const runner = readFileSync('perf/viewer-run.sh', 'utf8').replaceAll('\r\n', '\n')
  const entry = runner.indexOf('\nmkdir -p "$OUT"\n')
  assert.ok(entry > 0)
  const dependencies = `
OUT="$VIEWER_FIXTURE"
node() { if [[ "$1" == "$GUARD" ]]; then return 0; fi; command node "$@"; }
seed() { touch "$OUT/channel-ids.tsv"; }
sleep() { SECONDS=$((SECONDS + $1)); }
compose() {
  case "$*" in
    'ps -q api-1') printf 'api-1\\n';;
    'ps -q api-2') printf 'api-2\\n';;
    'exec -T mediamtx node --input-type=module '*) printf '%s' "$MOCK_START";;
    'exec -T mediamtx node -p '*)
      command node -e 'console.log(new Date(Date.parse(process.argv[1]) + Number(process.argv[2]) * 1000).toISOString())' "$MOCK_START" "$SECONDS";;
    'exec -T redis redis-cli '*) cat "$OUT/redis-memory.json";;
    'up '*|'ps '*|'images '*) return 0;;
    *) return 64;;
  esac
}
docker() {
  case "$1" in
    compose|version) return 0;;
    logs) shift;;
    *) return 64;;
  esac
  local since='' until=''
  while (( $# > 1 )); do
    case "$1" in
      --since) since="$2"; shift 2;;
      --until) until="$2"; shift 2;;
      --timestamps) shift;;
      *) return 64;;
    esac
  done
  if [[ "$1" == api-1 ]]; then
    awk -v since="$since" -v until="$until" '($1 >= since) && (until == "" || $1 <= until)' "$OUT/docker.log"
  fi
}
SECONDS=0
measure
`
  const bash = process.platform === 'win32' ? join(process.env.ProgramFiles, 'Git', 'bin', 'bash.exe') : 'bash'
  const command = spawnSync(bash, ['-s'], {
    input: runner.slice(0, entry) + dependencies,
    env: { ...process.env, VIEWER_FIXTURE: directory.replaceAll('\\', '/'), MOCK_START: at(0) },
    encoding: 'utf8',
  })
  assert.ifError(command.error)
  const { aggregation } = JSON.parse(readFileSync(join(directory, 'result.json'), 'utf8'))
  assert.deepEqual(
    { code: command.status, status: aggregation.status, rounds: aggregation.rounds, maxMs: aggregation.maxElapsedMs },
    { code: 1, status: 'fail', rounds: 36, maxMs: 6_000 },
  )
})

test('should hold the snapshot verdict when scheduled aggregation stops at 75 seconds without an error log and only a partial set of unexpired snapshots remains at 180 seconds', t => {
  const rounds = Array.from({ length: 15 }, (_, index) => [(index + 1) * 5, 100])
  const live = rounds.filter(([seconds]) => seconds + 120 > 180)
  assert.deepEqual(live.map(([seconds]) => seconds), [65, 70, 75])
  const directory = fixture(t, rounds, live.length)
  const command = spawnSync(process.execPath, ['perf/viewer-report.mjs', directory], { encoding: 'utf8' })
  assert.ifError(command.error)
  const { memory } = JSON.parse(command.stdout)
  assert.deepEqual(
    { code: command.status, status: memory.status, snapshots: memory.snapshots },
    { code: 2, status: 'invalid', snapshots: 3 },
  )
})
