// 채팅 전달 지연(#70). 한 방송(채팅방)에 연결 CONNS개를 열고, 로그인한 회원 SENDERS명이 합쳐 초당 RATE개를 보낸다.
// 받는 쪽이 메시지의 sentAt(서버가 받은 시각)과 받은 시각의 차이를 잰다(같은 PC라 시계가 같다).
//   MODE=target CONNS=500|2000 RATE=10|50  연결 램프 → 워밍업 30초 → 측정 3분. 합격 기준을 thresholds로 판정(측정 전에 정함, 바꾸지 않는다)
//   MODE=steps  CONNS=2000 STEPS=5,8,...    워밍업 → 단계마다 STEP_SECONDS, 단계 사이 10초 쉼. 판정하지 않고 단계별 p95를 기록
//   TARGET=nginx(기본)|direct               nginx를 거치거나(edge 대역에서 X-Forwarded-For로 IP를 나눈다) Spring 두 대에 직접 반씩
// 필요: -e CHANNEL=방송 중 채널 ID, 세션 파일 /secrets/chat-sessions.json(perf/chat-prepare.js가 만든다). 실행은 perf/chat-run.sh가 한다
import { Counter, Trend } from 'k6/metrics'
import { SharedArray } from 'k6/data'
import { WebSocket } from 'k6/websockets'
import { setTimeout } from 'k6/timers'
import exec from 'k6/execution'

// 받은 시각 − sentAt(ms). phase 태그는 보낸 시각(sentAt)이 든 구간
const deliveryMs = new Trend('chat_delivery_ms', true)
const sent = new Counter('chat_sent')
// 보낸 사람에게 돌아온 ERROR 프레임(RATE_LIMITED 등). 측정 설계가 맞으면 0
const sendRejected = new Counter('chat_send_rejected')
const connectFailed = new Counter('ws_connect_failed')
// 측정이 끝나기 전에 닫힌 연결 — "끊긴 연결 수"
const unexpectedClose = new Counter('ws_unexpected_close')
// 생성기 점검: 보내기 타이머가 예정보다 늦게 돈 정도(ms)와, 연결이 열려 있지 않아 못 보낸 수. 늦으면 생성기가 밀린 것이다
const sendLagMs = new Trend('k6_send_lag_ms', true)
const sendSkipped = new Counter('chat_send_skipped')
const deliveryNegative = new Counter('chat_delivery_negative')
// 벽시계 계단: 단조 시계 1초 타이머 사이에 Date.now()가 1000ms에서 벗어난 만큼(50ms 넘는 것만). VU 1이 잰다
const clockSteps = new Counter('clock_steps')
const clockStepMs = new Trend('clock_step_ms')
const CLOCK_STEP_MIN_MS = 50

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
// VU 하나가 연결 여러 개를 연다(k6/websockets는 VU 하나에서 연결 여럿을 비동기로 다룬다). 연결마다 VU를 두면 2,000 VU의 메모리가 생성기를 누른다
const CONNS_PER_VU = Number(__ENV.CONNS_PER_VU || 20)
const TARGET = __ENV.TARGET || 'nginx'
const CHANNEL = Number(__ENV.CHANNEL)
if (!CHANNEL) throw new Error('CHANNEL이 필요하다 (-e CHANNEL=방송 중 채널 ID)')
// 채팅 연결은 허용된 Origin이 있어야 한다(ChatHandshakeInterceptor)
const ORIGIN = 'http://localhost:8000'
// 보내는 회원의 세션 쿠키("SESSION=..."). 결과 파일에 남지 않게 setup_data가 아니라 파일에서 읽는다
const SESSIONS = new SharedArray('sessions', () => JSON.parse(open('/secrets/chat-sessions.json')))
if (SESSIONS.length < SENDERS) throw new Error(`세션이 ${SESSIONS.length}개뿐이다(필요 ${SENDERS}) — chat-prepare.js를 먼저 돌린다`)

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
    clock_steps: ['count>=0'],
    clock_step_ms: ['count>=0'],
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
    t[`k6_send_lag_ms{phase:${p.name}}`] = ['p(99)>=0']
    t[`chat_send_skipped{phase:${p.name}}`] = ['count>=0']
    t[`chat_delivery_negative{phase:${p.name}}`] = ['count>=0']
    t[`chat_send_rejected{phase:${p.name}}`] = (t[`chat_send_rejected{phase:${p.name}}`] || []).concat(['count>=0'])
  }
  return t
}

const PHASES = phases()
// 마지막 구간 뒤 5초는 늦게 도착하는 메시지를 받으려고 연결을 열어 둔다
const END_SECONDS = PHASES[PHASES.length - 1].end + 5

export const options = {
  scenarios: {
    chat: {
      executor: 'per-vu-iterations',
      vus: Math.ceil(CONNS / CONNS_PER_VU),
      iterations: 1,
      maxDuration: `${END_SECONDS + 60}s`,
    },
  },
  thresholds: thresholds(),
  // 받은 수는 chat_delivery_ms의 count로 센다(메시지마다 지표를 하나만 기록해 생성기 부담을 줄인다)
  summaryTrendStats: ['count', 'min', 'med', 'avg', 'p(90)', 'p(95)', 'p(99)', 'max'],
}

// 모든 VU가 같은 시각을 기준으로 구간을 나눈다
export function setup() {
  return { start: Date.now() + 3000 }
}

function phaseAt(start, time) {
  const s = (time - start) / 1000
  for (const p of PHASES) if (s >= p.start && s < p.end) return p.name
  return 'other'
}

// nginx 경유: round-robin이 api-1·api-2에 나눈다. 직결(진단): 연결 번호 홀짝으로 반씩
function urlFor(conn) {
  if (TARGET === 'direct') return `ws://api-${(conn % 2) + 1}:8080/ws/chat?channelId=${CHANNEL}`
  return `ws://nginx-edge/ws/chat?channelId=${CHANNEL}`
}

// 연결 9개마다 다른 사용자 IP(100.64.0.0/10 — 공인 IP가 아닌 대역). nginx IP당 채팅 연결 10개 한도 아래
function ipFor(conn) {
  const n = Math.floor(conn / 9)
  return `100.66.${Math.floor(n / 250)}.${(n % 250) + 1}`
}

// Date.now()(벽시계) 시각 at까지 기다린다. 이 PC의 Docker VM은 벽시계가 약 30초마다 최대 약 1초씩 뒤로 물려
// k6 타이머가 쓰는 단조 시계와 어긋나고, 긴 setTimeout 하나는 벽시계 기준으로 일찍 끝난다(1차 측정에서 마지막 구간 누락). 1초 이하로 나눠 다시 잰다
function atWallTime(at, fn) {
  const left = at - Date.now()
  if (left <= 0) return fn()
  setTimeout(() => atWallTime(at, fn), Math.min(left, 1000))
}

// 구간에서 보낼 메시지 수. scheduleSends와 같은 식(n < rate × 구간 길이)으로 센다 — 실행기가 보낸 수와 정확히 맞춰 본다
function plannedCount(p) {
  let c = 0
  for (let n = 0; n < p.rate * (p.end - p.start); n++) c++
  return c
}

// 단조 시계 1초마다 벽시계가 얼마나 갔는지 본다. 1000ms에서 CLOCK_STEP_MIN_MS 넘게 벗어나면 계단으로 남긴다
function watchClock(endAt) {
  let prev = Date.now()
  const tick = () => {
    const now = Date.now()
    const step = now - prev - 1000
    prev = now
    if (Math.abs(step) > CLOCK_STEP_MIN_MS) {
      clockSteps.add(1)
      clockStepMs.add(step)
    }
    if (now < endAt) setTimeout(tick, 1000)
  }
  setTimeout(tick, 1000)
}

// 보내는 회원 k(0..SENDERS-1)는 구간마다 메시지 번호 k, k+SENDERS, k+2·SENDERS…를 맡는다. n번 메시지는 구간 시작 + n/rate초.
// 합쳐서 정확히 초당 rate개, 1인 간격 SENDERS/rate초(초당 56이어도 1.79초 — 5초 5개 한도 아래)
function scheduleSends(ws, k, start) {
  const times = []
  for (const p of PHASES) {
    for (let n = k; n < p.rate * (p.end - p.start); n += SENDERS) times.push(start + p.start * 1000 + (n * 1000) / p.rate)
  }
  let i = 0
  const next = () => {
    if (i >= times.length) return
    const at = times[i++]
    atWallTime(at, () => {
      const phase = phaseAt(start, at)
      sendLagMs.add(Date.now() - at, { phase })
      if (ws.readyState !== 1) sendSkipped.add(1, { phase, state: String(ws.readyState) })
      if (ws.readyState === 1) {
        // 보내는 형식은 화면과 같다({"text": ...}, ChatWebSocketHandler.handleTextMessage)
        ws.send(JSON.stringify({ text: `perf ${k}-${i}` }))
        sent.add(1, { phase })
      }
      next()
    })
  }
  next()
}

function connect(conn, start) {
  const headers = { Origin: ORIGIN }
  if (TARGET === 'nginx') headers['X-Forwarded-For'] = ipFor(conn)
  const sender = conn < SENDERS
  if (sender) headers.Cookie = SESSIONS[conn]
  const ws = new WebSocket(urlFor(conn), null, { headers })
  let opened = false
  let closing = false
  ws.onopen = () => {
    opened = true
    if (sender) scheduleSends(ws, conn, start)
    atWallTime(start + END_SECONDS * 1000, () => {
      closing = true
      ws.close()
    })
  }
  ws.onmessage = (e) => {
    const now = Date.now()
    const m = JSON.parse(e.data)
    if (m.type === 'ERROR') {
      sendRejected.add(1, { phase: phaseAt(start, now), code: String(m.code) })
      return
    }
    // 데모 봇 등 이 측정이 보내지 않은 메시지는 뺀다
    if (m.type !== 'CHAT' || typeof m.text !== 'string' || !m.text.startsWith('perf ')) return
    const phase = phaseAt(start, m.sentAt)
    deliveryMs.add(now - m.sentAt, { phase })
    // 벽시계가 뒤로 물린 순간을 걸친 메시지는 음수(또는 작게)로 잡힌다. 몇 개였는지 남긴다
    if (now < m.sentAt) deliveryNegative.add(1, { phase })
  }
  ws.onerror = () => {
    if (!opened) connectFailed.add(1)
  }
  ws.onclose = () => {
    if (opened && !closing) unexpectedClose.add(1)
  }
}

// 연결은 램프 구간의 90% 안에 고르게 연다(워밍업 전에 다 붙도록)
export default function (data) {
  if (exec.vu.idInTest === 1) watchClock(data.start + END_SECONDS * 1000)
  const first = (exec.vu.idInTest - 1) * CONNS_PER_VU
  for (let conn = first; conn < Math.min(first + CONNS_PER_VU, CONNS); conn++) {
    const at = data.start + (conn / CONNS) * RAMP_SECONDS * 900
    atWallTime(at, () => connect(conn, data.start))
  }
}

export function handleSummary(data) {
  delete data.setup_data
  // 실행기(chat-check.mjs)가 보낸 수·받은 비율을 맞춰 볼 계획
  data.plan = { conns: CONNS, phases: PHASES.map((p) => ({ ...p, planned: plannedCount(p) })) }
  const out = {}
  if (__ENV.OUT) out[__ENV.OUT] = JSON.stringify(data, null, 2)
  out.stdout = textSummary(data)
  return out
}

// 구간별 한 줄: 보낸 수·초당·받은 수·지연 p50·p95·p99·max·거절
function textSummary(data) {
  const m = data.metrics
  const count = (k) => m[k]?.values.count ?? 0
  const f = (v) => (v === undefined ? '-' : v.toFixed(1))
  const lines = [`mode=${MODE} target=${TARGET} conns=${CONNS} rate=${RATE} senders=${SENDERS}`,
    'phase  sent  sent/s  received  p50  p95  p99  max  rejected']
  for (const p of PHASES) {
    const d = m[`chat_delivery_ms{phase:${p.name}}`]?.values
    const n = count(`chat_sent{phase:${p.name}}`)
    lines.push([p.name, n, (n / (p.end - p.start)).toFixed(1), (d?.count ?? 0),
      f(d?.med), f(d?.['p(95)']), f(d?.['p(99)']), f(d?.max), count(`chat_send_rejected{phase:${p.name}}`)].join('  '))
  }
  lines.push(PHASES.map((p) => `${p.name}: send_lag_p99=${f(m[`k6_send_lag_ms{phase:${p.name}}`]?.values['p(99)'])} skipped=${count(`chat_send_skipped{phase:${p.name}}`)} negative=${count(`chat_delivery_negative{phase:${p.name}}`)}`).join('  '))
  lines.push(`clock_steps=${count('clock_steps')} clock_step_min=${f(m.clock_step_ms?.values.min)} clock_step_max=${f(m.clock_step_ms?.values.max)}`)
  lines.push(`ws_connect_failed=${count('ws_connect_failed')} ws_unexpected_close=${count('ws_unexpected_close')}`)
  const failed = Object.entries(m).filter(([, v]) => v.thresholds && Object.values(v.thresholds).some((t) => !t.ok))
  lines.push(failed.length ? `thresholds FAILED: ${failed.map(([k]) => k).join(', ')}` : 'thresholds ok')
  return lines.join('\n') + '\n'
}
