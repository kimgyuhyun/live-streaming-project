import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { judgeAggregation, judgeMemory } from './viewer-check.mjs'

const [directory] = process.argv.slice(2)

function aggregation() {
  const rounds = []
  const errors = []
  for (const instance of ['api-1', 'api-2']) {
    try {
      const lines = readFileSync(join(directory, `${instance}-aggregation.tsv`), 'utf8').trim().split(/\r?\n/)
      for (const line of lines) {
        if (!line) continue
        const [time, kind, sessions, broadcasts, elapsedMs] = line.split('\t')
        if (kind !== 'success') {
          errors.push({ instance, time, reason: kind, cause: sessions, elapsedMs: broadcasts })
          continue
        }
        rounds.push({
          instance, time,
          sessions: Number.parseInt(sessions, 10),
          broadcasts: Number.parseInt(broadcasts, 10),
          elapsedMs: Number.parseInt(elapsedMs, 10),
        })
      }
    } catch {
      errors.push({ instance, reason: 'aggregation-log-unavailable' })
    }
  }
  const observed = judgeAggregation(rounds)
  const result = errors.length ? { status: 'invalid', reason: 'aggregation-errors', errors } : observed
  return { ...result, rounds: rounds.length }
}

function memory() {
  try {
    const [time, usedMemory, rows] = JSON.parse(readFileSync(join(directory, 'redis-memory.json'), 'utf8'))
    const snapshots = rows.map(([, rankBytes, countBytes]) => ({ rankBytes, countBytes }))
    return { ...judgeMemory(snapshots), time, snapshots: snapshots.length, usedMemory }
  } catch {
    return { status: 'invalid', reason: 'memory-sample-unavailable' }
  }
}

const result = { aggregation: aggregation(), memory: memory() }
console.log(JSON.stringify(result, null, 2))
if (Object.values(result).some(metric => metric.status === 'invalid')) process.exitCode = 2
else if (Object.values(result).some(metric => metric.status === 'fail')) process.exitCode = 1
