// 채팅 전달 지연(#70). 한 방송(채팅방)에 연결 CONNS개를 열고, 로그인한 회원 SENDERS명이 합쳐 초당 RATE개를 보낸다.
// 받는 쪽이 메시지의 sentAt(서버가 받은 시각)과 받은 시각의 차이를 잰다(같은 PC라 시계가 같다).
//   MODE=target CONNS=500|2000 RATE=10|50  연결 램프 → 워밍업 30초 → 측정 3분. 합격 기준을 thresholds로 판정(측정 전에 정함, 바꾸지 않는다)
//   MODE=steps  CONNS=2000 STEPS=5,8,...    워밍업 → 단계마다 STEP_SECONDS, 단계 사이 10초 쉼. 판정하지 않고 단계별 p95를 기록
//   TARGET=nginx(기본)|direct               nginx를 거치거나(edge 대역에서 X-Forwarded-For로 IP를 나눈다) Spring 두 대에 직접 반씩
// 필요: -e CHANNEL=방송 중 채널 ID, 세션 파일 /secrets/chat-sessions.json(perf/chat-prepare.js가 만든다). 실행은 perf/chat-run.sh가 한다
import { Counter, Trend } from 'k6/metrics'

// 받은 시각 − sentAt(ms). phase 태그는 보낸 시각(sentAt)이 든 구간
const deliveryMs = new Trend('chat_delivery_ms', true)
const sent = new Counter('chat_sent')
const received = new Counter('chat_received')
// 보낸 사람에게 돌아온 ERROR 프레임(RATE_LIMITED 등). 측정 설계가 맞으면 0
const sendRejected = new Counter('chat_send_rejected')
const connectFailed = new Counter('ws_connect_failed')
// 측정이 끝나기 전에 닫힌 연결 — "끊긴 연결 수"
const unexpectedClose = new Counter('ws_unexpected_close')

const MODE = __ENV.MODE || 'target'
const CONNS = Number(__ENV.CONNS || 500)
const RATE = Number(__ENV.RATE || 10)
const SENDERS = Number(__ENV.SENDERS || 100)
const STEPS = (__ENV.STEPS || '5,8,11,17,25,38,56').split(',').map(Number)
const RAMP_SECONDS = Number(__ENV.RAMP_SECONDS || 20)
const WARMUP_SECONDS = Number(__ENV.WARMUP_SECONDS || 30)
const MEASURE_SECONDS = Number(__ENV.MEASURE_SECONDS || 180)
const STEP_SECONDS = Number(__ENV.STEP_SECONDS || 30)
const REST_SECONDS = 10
const WARMUP_RATE = 10

// 보내는 구간. start·end는 시작 기준 초
export function phases() {
  if (MODE === 'target') {
    return [
      { name: 'warmup', start: RAMP_SECONDS, end: RAMP_SECONDS + WARMUP_SECONDS, rate: RATE },
      { name: 'measure', start: RAMP_SECONDS + WARMUP_SECONDS, end: RAMP_SECONDS + WARMUP_SECONDS + MEASURE_SECONDS, rate: RATE },
    ]
  }
  const result = [{ name: 'warmup', start: RAMP_SECONDS, end: RAMP_SECONDS + WARMUP_SECONDS, rate: WARMUP_RATE }]
  STEPS.forEach((rate, i) => {
    const start = RAMP_SECONDS + WARMUP_SECONDS + REST_SECONDS + i * (STEP_SECONDS + REST_SECONDS)
    result.push({ name: `s${rate}`, start, end: start + STEP_SECONDS, rate })
  })
  return result
}

// 합격 기준(사양 6절, 이슈 #70 — 측정 전에 정함, 바꾸지 않는다)과 측정 유효 조건
function thresholds() {
  const t = {
    ws_connect_failed: ['count==0'],
    ws_unexpected_close: ['count>=0'],
  }
  if (MODE === 'target') {
    t['chat_delivery_ms{phase:measure}'] = ['p(95)<=300']
    t['chat_send_rejected{phase:measure}'] = ['count==0']
    t['chat_sent{phase:measure}'] = [`count>=${Math.ceil(RATE * MEASURE_SECONDS * 0.9)}`]
  }
  // k6는 기준을 건 하위 지표만 요약에 남긴다. 구간별 수치를 남기려고 항상 참인 기준을 건다
  for (const p of phases()) {
    t[`chat_delivery_ms{phase:${p.name}}`] = (t[`chat_delivery_ms{phase:${p.name}}`] || []).concat(['p(99)>=0'])
    t[`chat_sent{phase:${p.name}}`] = (t[`chat_sent{phase:${p.name}}`] || []).concat(['count>=0'])
    t[`chat_received{phase:${p.name}}`] = ['count>=0']
    t[`chat_send_rejected{phase:${p.name}}`] = (t[`chat_send_rejected{phase:${p.name}}`] || []).concat(['count>=0'])
  }
  return t
}

export const options = {
  thresholds: thresholds(),
  summaryTrendStats: ['min', 'med', 'avg', 'p(90)', 'p(95)', 'p(99)', 'max'],
}

export default function () {
  throw new Error('not implemented')
}
