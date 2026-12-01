import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { donate } from './donations.ts'

const KEY = '3f2b8c1e-9a4d-4e7b-b6c5-0d1e2f3a4b5c'

const fetchMock = vi.fn<typeof fetch>()

beforeEach(() => {
  vi.useFakeTimers()
  vi.stubGlobal('fetch', fetchMock)
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  fetchMock.mockReset()
})

// 응답을 주지 않다가, 보낸 쪽이 끊으면(abort) 그때 실패하는 모의 서버
function noResponseUntilAborted(_input: RequestInfo | URL, init?: RequestInit): Promise<Response> {
  return new Promise((_resolve, reject) => {
    init?.signal?.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')))
  })
}

describe('donate', () => {
  it('should resend the donation with the same key when the first response does not arrive within 5 seconds', async () => {
    fetchMock
      .mockImplementationOnce(noResponseUntilAborted)
      .mockResolvedValueOnce(
        new Response(JSON.stringify({ donationId: 1, amount: 300, balance: 700 }), {
          status: 201,
          headers: { 'Content-Type': 'application/json' },
        }),
      )

    const result = donate(7, 300, '', KEY).catch((e) => e)
    await vi.advanceTimersByTimeAsync(5_000)
    await result

    expect(fetchMock.mock.calls.map(([, init]) => new Headers(init?.headers).get('Idempotency-Key'))).toEqual([
      KEY,
      KEY,
    ])
  })
})
