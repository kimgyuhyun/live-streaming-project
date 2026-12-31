import { ApiError, api } from './client.ts'

// 같은 충전·후원 요청을 한 번만 처리하게 하는 보내기(#74, PRD donation D2).
// 화면이 누를 때 만든 키를 Idempotency-Key 헤더로 싣고, 응답을 못 받으면 같은 키로 다시 보낸다

export const REQUEST_TIMEOUT_MS = 5_000
export const NETWORK_RETRIES = 2

// 에러 본문의 code. 본문이 JSON이 아니거나 code가 없으면 undefined
function codeOf(e: ApiError): unknown {
  return typeof e.body === 'object' && e.body !== null && 'code' in e.body ? e.body.code : undefined
}

function isInProgress(e: unknown): e is ApiError {
  return e instanceof ApiError && e.status === 409 && codeOf(e) === 'POINT_REQUEST_IN_PROGRESS'
}

function wait(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

// 한 번 보낸다. 5초 안에 응답이 없으면 끊는다(fetch가 AbortError로 실패한다)
async function sendOnce<T>(path: string, body: unknown, key: string): Promise<T> {
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), REQUEST_TIMEOUT_MS)
  try {
    return await api<T>(path, {
      method: 'POST',
      headers: { 'Idempotency-Key': key },
      body: JSON.stringify(body),
      signal: controller.signal,
    })
  } finally {
    clearTimeout(timer)
  }
}

// 같은 키로 POST. 5초 안에 응답이 없거나 네트워크 오류면 같은 키로 2번까지 다시 보낸다.
// 409 POINT_REQUEST_IN_PROGRESS면 Retry-After초(없으면 1초) 기다렸다 같은 키로 다시(2번에 세지 않는다 —
// 서버가 30초 뒤 넘겨받으므로 끝이 있다). 그 밖의 응답은 api()와 같다
export async function postPointRequest<T>(path: string, body: unknown, key: string): Promise<T> {
  let networkFailures = 0
  for (;;) {
    try {
      return await sendOnce<T>(path, body, key)
    } catch (e) {
      if (isInProgress(e)) {
        await wait((Number(e.headers?.get('Retry-After')) || 1) * 1_000)
      } else if (!(e instanceof ApiError) && networkFailures < NETWORK_RETRIES) {
        networkFailures += 1
      } else {
        throw e
      }
    }
  }
}

// 이 실패 뒤에도 같은 키를 계속 써야 하는가. 응답을 못 받은 것(네트워크·시간 초과)·5xx·409 처리 중이면 true,
// 서버가 결과를 준 것(저장된 실패·422·400)이면 false.
// 429는 POINT_RATE_LIMITED만 저장된 실패다. 그 밖의 429(nginx가 막음)와 401(로그인이 풀림)은 처리 전에 거절된 것이라 앞선 요청의 결과를 모른다
export function keepsKey(error: unknown): boolean {
  if (!(error instanceof ApiError)) return true
  if (error.status === 401) return true
  if (error.status === 429) return codeOf(error) !== 'POINT_RATE_LIMITED'
  return error.status >= 500 || isInProgress(error)
}
