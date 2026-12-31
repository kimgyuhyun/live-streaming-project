import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from './client.ts'
import { keepsKey, postPointRequest } from './pointRequest.ts'

const KEY = '3f2b8c1e-9a4d-4e7b-b6c5-0d1e2f3a4b5c'

const fetchMock = vi.fn<typeof fetch>()

function json(status: number, body: unknown, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json', ...headers } })
}

// 보낸 요청마다 실은 Idempotency-Key
function sentKeys(): (string | null)[] {
  return fetchMock.mock.calls.map(([, init]) => new Headers(init?.headers).get('Idempotency-Key'))
}

beforeEach(() => {
  vi.useFakeTimers()
  vi.stubGlobal('fetch', fetchMock)
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  fetchMock.mockReset()
})

describe('postPointRequest', () => {
  it('should send the key in the Idempotency-Key header', async () => {
    fetchMock.mockResolvedValue(json(201, { amount: 1_000, balance: 1_000 }))

    await postPointRequest('/me/points/charges', { amount: 1_000 }, KEY)

    expect(sentKeys()).toEqual([KEY])
  })

  it('should wait the Retry-After seconds and resend with the same key when the server answers 409 POINT_REQUEST_IN_PROGRESS', async () => {
    fetchMock
      .mockResolvedValueOnce(json(409, { code: 'POINT_REQUEST_IN_PROGRESS', message: '처리 중입니다' }, { 'Retry-After': '2' }))
      .mockResolvedValueOnce(json(201, { amount: 1_000, balance: 1_000 }))

    const result = postPointRequest('/me/points/charges', { amount: 1_000 }, KEY)
    await vi.advanceTimersByTimeAsync(1_999)
    const beforeWait = fetchMock.mock.calls.length
    await vi.advanceTimersByTimeAsync(1)
    await result

    expect({ beforeWait, keys: sentKeys() }).toEqual({ beforeWait: 1, keys: [KEY, KEY] })
  })

  it('should not resend when the response arrives 4.9 seconds after sending', async () => {
    fetchMock.mockImplementationOnce(
      () => new Promise((resolve) => setTimeout(() => resolve(json(201, { amount: 1_000, balance: 1_000 })), 4_900)),
    )

    const result = postPointRequest('/me/points/charges', { amount: 1_000 }, KEY)
    await vi.advanceTimersByTimeAsync(10_000)
    await result

    expect(fetchMock).toHaveBeenCalledTimes(1)
  })

  it('should resend with the same key when a network error occurs', async () => {
    fetchMock
      .mockRejectedValueOnce(new TypeError('Failed to fetch'))
      .mockResolvedValueOnce(json(201, { amount: 1_000, balance: 1_000 }))

    await postPointRequest('/me/points/charges', { amount: 1_000 }, KEY)

    expect(sentKeys()).toEqual([KEY, KEY])
  })

  it('should throw after the third attempt when every attempt fails with a network error', async () => {
    fetchMock.mockRejectedValue(new TypeError('Failed to fetch'))

    await expect(postPointRequest('/me/points/charges', { amount: 1_000 }, KEY)).rejects.toBeInstanceOf(TypeError)
    expect(fetchMock).toHaveBeenCalledTimes(3)
  })

  it('should throw the ApiError without resending when the server answers 409 POINT_INSUFFICIENT', async () => {
    fetchMock.mockResolvedValue(json(409, { code: 'POINT_INSUFFICIENT', message: '보유 포인트가 부족합니다' }))

    const error = await postPointRequest('/channels/7/donations', { amount: 300, message: '' }, KEY).catch((e) => e)

    expect({ status: (error as ApiError).status, calls: fetchMock.mock.calls.length }).toEqual({ status: 409, calls: 1 })
  })
})

describe('keepsKey', () => {
  it('should keep the key after a network error', () => {
    expect(keepsKey(new TypeError('Failed to fetch'))).toBe(true)
  })

  it('should keep the key after a 500 response', () => {
    expect(keepsKey(new ApiError(500, null))).toBe(true)
  })

  it('should drop the key after 409 POINT_INSUFFICIENT', () => {
    expect(keepsKey(new ApiError(409, { code: 'POINT_INSUFFICIENT', message: '보유 포인트가 부족합니다' }))).toBe(false)
  })

  it('should drop the key after 422 POINT_REQUEST_KEY_REUSED', () => {
    expect(keepsKey(new ApiError(422, { code: 'POINT_REQUEST_KEY_REUSED', message: '다릅니다' }))).toBe(false)
  })

  it('should keep the key after a 429 RATE_LIMITED that never reached the server', () => {
    expect(keepsKey(new ApiError(429, { code: 'RATE_LIMITED', message: '요청이 너무 많습니다' }))).toBe(true)
  })

  it('should keep the key after a 429 whose body is not JSON', () => {
    expect(keepsKey(new ApiError(429, '<html>429 Too Many Requests</html>'))).toBe(true)
  })

  it('should keep the key after a 401 that never reached the donation or charge', () => {
    expect(keepsKey(new ApiError(401, { code: 'UNAUTHENTICATED', message: '로그인이 필요합니다' }))).toBe(true)
  })

  it('should drop the key after 429 POINT_RATE_LIMITED', () => {
    expect(keepsKey(new ApiError(429, { code: 'POINT_RATE_LIMITED', message: '잠시 후 다시 시도해 주세요' }))).toBe(false)
  })
})
