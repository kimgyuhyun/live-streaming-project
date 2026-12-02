// 채팅 측정(#70) 준비: 보내는 회원 SENDERS명(chat0~)을 공개 가입 API로 만들고(이미 있으면 409) 로그인해,
// 세션 쿠키를 /secrets/chat-sessions.json(perf/.secrets/, gitignore)에 쓴다. 측정 스택당 한 번(세션 7일).
//   $P --profile perf run --rm -e PERF_PASSWORD k6 run -q --include-system-env-vars /perf/chat-prepare.js
import { NGINX, PASSWORD, params, sessionOf, inBatches } from './donation-common.js'

const SENDERS = Number(__ENV.SENDERS || 100)
export const options = { setupTimeout: '5m', iterations: 1, vus: 1 }

// 회원마다 다른 사용자 IP(nginx /api/ IP 제한을 회원별로 센다). 부하 연결(100.66.x)·후원 회원(100.64.x)과 겹치지 않는 대역
const ip = (i) => `100.65.${Math.floor(i / 250)}.${(i % 250) + 1}`
const email = (i) => `chat${i}@perf.local`

export function setup() {
  const signUps = []
  for (let i = 0; i < SENDERS; i++) {
    signUps.push({ method: 'POST', url: `${NGINX}/api/members`,
      body: JSON.stringify({ email: email(i), password: PASSWORD, nickname: `chat${i}` }), params: params({ ip: ip(i) }) })
  }
  const created = inBatches(signUps, 20, [201, 409], '가입').filter((r) => r.status === 201).length
  const logins = []
  for (let i = 0; i < SENDERS; i++) {
    logins.push({ method: 'POST', url: `${NGINX}/api/auth/login`,
      body: JSON.stringify({ email: email(i), password: PASSWORD }), params: params({ ip: ip(i) }) })
  }
  const cookies = inBatches(logins, 20, [200], '로그인').map(sessionOf)
  return { created, cookies }
}

export default function () {}

// 세션은 파일에만 쓴다. 화면에는 개수만
export function handleSummary(data) {
  const { created, cookies } = data.setup_data
  return {
    '/secrets/chat-sessions.json': JSON.stringify(cookies),
    stdout: `가입 ${created}명(나머지는 이미 있음), 세션 ${cookies.length}개를 /secrets/chat-sessions.json에 썼다\n`,
  }
}
