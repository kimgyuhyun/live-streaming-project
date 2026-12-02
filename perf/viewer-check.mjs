export function judgeAggregation(rounds) {
  if (!rounds?.length) return { status: 'invalid', reason: 'aggregation-sample-missing' }

  let maxElapsedMs = 0
  for (const { broadcasts, sessions, elapsedMs } of rounds) {
    if (!Number.isSafeInteger(elapsedMs) || elapsedMs < 0) {
      return { status: 'invalid', reason: 'aggregation-duration-missing' }
    }
    if (broadcasts !== 1_000) return { status: 'invalid', reason: 'broadcast-count-mismatch', observed: broadcasts }
    if (sessions !== 10_000) return { status: 'invalid', reason: 'session-count-mismatch', observed: sessions }
    maxElapsedMs = Math.max(maxElapsedMs, elapsedMs)
  }
  return { status: maxElapsedMs <= 5_000 ? 'pass' : 'fail', maxElapsedMs }
}

export function judgeMemory(snapshots) {
  if (!snapshots?.length) return { status: 'invalid', reason: 'memory-sample-missing' }

  let totalBytes = 0
  for (const { rankBytes, countBytes } of snapshots) {
    if (!Number.isSafeInteger(rankBytes) || rankBytes < 1 || !Number.isSafeInteger(countBytes) || countBytes < 1) {
      return { status: 'invalid', reason: 'snapshot-memory-missing' }
    }
    totalBytes += rankBytes + countBytes
  }
  return { status: totalBytes <= 10_000_000 ? 'pass' : 'fail', totalBytes }
}
