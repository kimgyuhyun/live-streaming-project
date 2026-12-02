import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { judgeAggregation, judgeMemory } from './viewer-check.mjs'

const [directory] = process.argv.slice(2)
const LOCK_MS = 4_000
const SNAPSHOT_TTL_MS = 120_000
// 시작 사이에 락 기간 두 개가 들어가면 완료 기록이 없는 회차가 끼었을 수 있다.
const MAX_ROUND_GAP_MS = 2 * LOCK_MS

function observation() {
  try {
    const meta = readFileSync(join(directory, 'meta.txt'), 'utf8')
    const start = Date.parse(meta.match(/^observation_start (\S+)$/m)?.[1])
    const end = Date.parse(meta.match(/^observation_end (\S+)$/m)?.[1])
    if (start < end) return { start, end }
  } catch {
    // 시작 또는 종료 파일이 없다면 판정에 사용할 관측 구간도 없다.
  }
  return null
}

function logRecords() {
  const rounds = []
  const errors = []
  for (const instance of ['api-1', 'api-2']) {
    try {
      const lines = readFileSync(join(directory, `${instance}-aggregation.tsv`), 'utf8').trim().split(/\r?\n/)
      for (const line of lines) {
        if (!line) continue
        const [time, kind, sessions, broadcasts, elapsedMs] = line.split('\t')
        const completed = Date.parse(time)
        if (kind !== 'success' || !Number.isFinite(completed)) {
          const failedDuration = broadcasts?.match(/^elapsedMs=([0-9]+)$/)?.[1]
          errors.push({
            instance, time, completed, started: completed - Number(failedDuration),
            reason: kind === 'success' ? 'aggregation-timestamp-invalid' : kind,
            cause: sessions, elapsedMs: broadcasts,
          })
          continue
        }
        const duration = Number.parseInt(elapsedMs, 10)
        rounds.push({
          completed, started: completed - duration,
          sessions: Number.parseInt(sessions, 10),
          broadcasts: Number.parseInt(broadcasts, 10),
          elapsedMs: duration,
        })
      }
    } catch {
      errors.push({ instance, reason: 'aggregation-log-unavailable' })
    }
  }
  return { rounds, errors }
}

function aggregation(window, log) {
  if (!window) return { status: 'invalid', reason: 'observation-window-unavailable' }

  const errors = log.errors.filter(({ started }) => !Number.isFinite(started) || (started >= window.start && started <= window.end))
  const rounds = log.rounds
    .filter(({ started }) => !Number.isFinite(started) || (started >= window.start && started <= window.end))
    .sort((a, b) => a.started - b.started)
  if (errors.length) return { status: 'invalid', reason: 'aggregation-errors', errors, rounds: rounds.length }

  const verdict = judgeAggregation(rounds)
  const closed = rounds.length && window.end - rounds.at(-1).started < LOCK_MS
    && rounds.every(({ started }, index) => index === 0 || started - rounds[index - 1].started < MAX_ROUND_GAP_MS)
  if (verdict.status !== 'invalid' && !closed) {
    return { ...verdict, status: 'invalid', reason: 'aggregation-cutoff-unverified', rounds: rounds.length }
  }
  return { ...verdict, rounds: rounds.length }
}

function memory(window, log) {
  try {
    const [time, usedMemory, rows] = JSON.parse(readFileSync(join(directory, 'redis-memory.json'), 'utf8'))
    const snapshots = rows.map(([, rankBytes, countBytes]) => ({ rankBytes, countBytes }))
    const result = { ...judgeMemory(snapshots), time, snapshots: snapshots.length, usedMemory }
    if (result.status === 'invalid') return result

    const sample = Number(time[0]) * 1_000 + Number(time[1]) / 1_000
    const oldest = sample - SNAPSHOT_TTL_MS
    if (!window || !(window.start <= oldest) || !Number.isSafeInteger(usedMemory) || usedMemory <= 0) {
      return { ...result, status: 'invalid', reason: 'snapshot-observation-unavailable' }
    }
    const publications = log.rounds
      .filter(({ completed }) => completed >= oldest && completed <= sample)
      .sort((a, b) => a.completed - b.completed)
    const relevantErrors = log.errors.some(({ completed }) => !Number.isFinite(completed) || (completed >= oldest && completed <= sample))
    const continuous = publications.length === snapshots.length
      && publications.every(({ completed }, index) => completed - (publications[index - 1]?.completed ?? oldest) < MAX_ROUND_GAP_MS)
      && sample - publications.at(-1).completed < MAX_ROUND_GAP_MS
    if (!continuous || relevantErrors || judgeAggregation(publications).status === 'invalid') {
      return { ...result, status: 'invalid', reason: 'snapshot-publication-unverified' }
    }
    return result
  } catch {
    return { status: 'invalid', reason: 'memory-sample-unavailable' }
  }
}

const window = observation()
const log = logRecords()
const result = { aggregation: aggregation(window, log), memory: memory(window, log) }
console.log(JSON.stringify(result, null, 2))
if (Object.values(result).some(metric => metric.status === 'invalid')) process.exitCode = 2
else if (Object.values(result).some(metric => metric.status === 'fail')) process.exitCode = 1
