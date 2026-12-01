// 같은 충전·후원 요청을 한 번만 처리하게 하는 보내기(#74, PRD donation D2).
// 화면이 누를 때 만든 키를 Idempotency-Key 헤더로 싣고, 응답을 못 받으면 같은 키로 다시 보낸다

export const REQUEST_TIMEOUT_MS = 5_000
export const NETWORK_RETRIES = 2

// 같은 키로 POST. 5초 안에 응답이 없거나 네트워크 오류면 같은 키로 2번까지 다시 보낸다.
// 409 POINT_REQUEST_IN_PROGRESS면 Retry-After초(없으면 1초) 기다렸다 같은 키로 다시(2번에 세지 않는다 —
// 서버가 30초 뒤 넘겨받으므로 끝이 있다). 그 밖의 응답은 api()와 같다
export function postPointRequest<T>(path: string, body: unknown, key: string): Promise<T> {
  throw new Error(`not implemented ${path} ${String(body)} ${key}`)
}

// 이 실패 뒤에도 같은 키를 계속 써야 하는가. 응답을 못 받은 것(네트워크·시간 초과)·5xx·409 처리 중이면 true,
// 서버가 결과를 준 것(저장된 실패·422·400)이면 false
export function keepsKey(error: unknown): boolean {
  throw new Error(`not implemented ${String(error)}`)
}
