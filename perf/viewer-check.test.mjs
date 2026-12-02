import assert from 'node:assert/strict'
import { test } from 'node:test'
import { judgeAggregation, judgeMemory } from './viewer-check.mjs'

const validRound = { broadcasts: 1_000, sessions: 10_000, elapsedMs: 1_000 }
const firstSnapshot = { rankBytes: 3_000_000, countBytes: 2_000_000 }

test('passes aggregation at 4,999 ms', () => {
  assert.deepEqual(judgeAggregation([{ ...validRound, elapsedMs: 4_999 }]), {
    status: 'pass', maxElapsedMs: 4_999,
  })
})

test('passes aggregation at 5,000 ms', () => {
  assert.deepEqual(judgeAggregation([{ ...validRound, elapsedMs: 5_000 }]), {
    status: 'pass', maxElapsedMs: 5_000,
  })
})

test('fails aggregation when one round takes 5,001 ms', () => {
  assert.deepEqual(judgeAggregation([validRound, { ...validRound, elapsedMs: 5_001 }]), {
    status: 'fail', maxElapsedMs: 5_001,
  })
})

test('marks aggregation invalid when the observation contains no rounds', () => {
  assert.deepEqual(judgeAggregation([]), { status: 'invalid', reason: 'aggregation-sample-missing' })
})

test('marks aggregation invalid when a round has no elapsed time', () => {
  assert.deepEqual(judgeAggregation([validRound, { broadcasts: 1_000, sessions: 10_000 }]), {
    status: 'invalid', reason: 'aggregation-duration-missing',
  })
})

test('marks aggregation invalid when a round reports 9,999 sessions', () => {
  assert.deepEqual(judgeAggregation([validRound, { ...validRound, sessions: 9_999 }]), {
    status: 'invalid', reason: 'session-count-mismatch', observed: 9_999,
  })
})

test('marks aggregation invalid when a round reports 999 broadcasts', () => {
  assert.deepEqual(judgeAggregation([validRound, { ...validRound, broadcasts: 999 }]), {
    status: 'invalid', reason: 'broadcast-count-mismatch', observed: 999,
  })
})

test('passes Redis memory at 9,999,999 bytes', () => {
  assert.deepEqual(judgeMemory([firstSnapshot, { rankBytes: 3_000_000, countBytes: 1_999_999 }]), {
    status: 'pass', totalBytes: 9_999_999,
  })
})

test('passes Redis memory at 10,000,000 bytes', () => {
  assert.deepEqual(judgeMemory([firstSnapshot, { rankBytes: 3_000_000, countBytes: 2_000_000 }]), {
    status: 'pass', totalBytes: 10_000_000,
  })
})

test('fails Redis memory at 10,000,001 bytes', () => {
  assert.deepEqual(judgeMemory([firstSnapshot, { rankBytes: 3_000_000, countBytes: 2_000_001 }]), {
    status: 'fail', totalBytes: 10_000_001,
  })
})

test('marks Redis memory invalid when the observation contains no snapshots', () => {
  assert.deepEqual(judgeMemory([]), { status: 'invalid', reason: 'memory-sample-missing' })
})

test('marks Redis memory invalid when a snapshot has only one key', () => {
  assert.deepEqual(judgeMemory([firstSnapshot, { rankBytes: 3_000_000 }]), {
    status: 'invalid', reason: 'snapshot-memory-missing',
  })
})

test('marks Redis memory invalid when a key has no memory value', () => {
  assert.deepEqual(judgeMemory([firstSnapshot, { rankBytes: 3_000_000, countBytes: null }]), {
    status: 'invalid', reason: 'snapshot-memory-missing',
  })
})
