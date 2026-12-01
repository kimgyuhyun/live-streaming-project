// 후원 측정(#81) 스크립트가 같이 쓰는 것. k6 컨테이너 안에서 돈다(perf/compose.donation.yml).
import http from 'k6/http'

// 부하는 실제 nginx로(edge 대역에서 X-Forwarded-For를 믿는다), 재현은 Spring 두 대에 직접
// nginx-edge는 perf-edge 망에만 있는 별칭이다. k6가 기본 망 주소로 붙으면 nginx가 X-Forwarded-For를 믿지 않아 모든 요청이 한 IP가 된다
export const NGINX = 'http://nginx-edge'
export const SPRINGS = ['http://api-1:8080', 'http://api-2:8080']
// 상태를 바꾸는 요청은 허용된 Origin이 있어야 한다
const ORIGIN = 'http://localhost:8000'

export const MEMBERS = 2000
export const PASSWORD = __ENV.PERF_PASSWORD
if (!PASSWORD) throw new Error('PERF_PASSWORD가 필요하다 (컨테이너 환경변수 + --include-system-env-vars)')

// 부하 회원 perf0~perf1999, 재현 회원 repro1~repro3. 닉네임 규칙(2~12자, 영문·숫자)에 맞는다
export const memberEmail = (i) => `perf${i}@perf.local`
export const memberNickname = (i) => `perf${i}`
export const reproEmail = (n) => `repro${n}@perf.local`

// 회원마다 다른 사용자 IP(100.64.0.0/10 — 공인 IP가 아닌 대역). nginx IP 제한(초당 10)을 회원별로 센다
export const memberIp = (i) => `100.64.${Math.floor(i / 250)}.${(i % 250) + 1}`

// 요청마다 빈 쿠키 통을 준다. k6는 VU마다 쿠키 통을 두고 받은 Set-Cookie를 다음 요청에 자동으로 싣는다 —
// 한 VU가 2,000명을 차례로 로그인하면 앞 회원의 세션 쿠키가 다음 로그인에 실려 그 세션의 ID가 바뀐다(첫 스모크에서 500으로 드러남).
// 세션은 Cookie 헤더로만 직접 싣는다
export function params({ cookie, ip, key } = {}) {
  const h = { 'Content-Type': 'application/json', Origin: ORIGIN }
  if (cookie) h.Cookie = cookie
  if (ip) h['X-Forwarded-For'] = ip
  if (key) h['Idempotency-Key'] = key
  return { headers: h, jar: new http.CookieJar() }
}

export function sessionOf(res) {
  const set = res.cookies.SESSION
  if (res.status !== 200 || !set || set.length === 0) {
    throw new Error(`로그인 실패: HTTP ${res.status}`)
  }
  return `SESSION=${set[0].value}`
}

// 여러 요청을 묶음으로 보내 setup을 빨리 끝낸다. 실패하면 멈춘다(측정 전제가 깨진다)
export function inBatches(requests, size, expect, label) {
  const results = []
  for (let i = 0; i < requests.length; i += size) {
    const responses = http.batch(requests.slice(i, i + size))
    responses.forEach((res, j) => {
      if (!expect.includes(res.status)) {
        throw new Error(`${label} 실패(${i + j}번): HTTP ${res.status} ${res.body}`)
      }
    })
    results.push(...responses)
  }
  return results
}

export const uuid = () => crypto.randomUUID()

// 오류 본문의 code. 성공이면 상태 코드를 그대로
export function outcomeOf(res) {
  if (res.status === 201) return '201'
  try {
    return JSON.parse(res.body).code || String(res.status)
  } catch {
    return String(res.status)
  }
}
