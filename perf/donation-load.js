// 인기 채널 후원 부하(#81). 한 채널에 서로 다른 회원 2,000명이 후원한다(Spring 2개, 횟수 제한 켬). 실제 nginx를 거친다.
//   MODE=target RATE=100|500  워밍업 50/s 30초 → RATE 3분. 합격 기준을 thresholds로 판정(측정 전에 정함, 바꾸지 않는다)
//   MODE=steps                워밍업 → 500·600·700·800·900, 단계당 60초. 판정하지 않고 p95가 300ms를 넘는 지점을 기록
//   MODE=steps STEPS=200,300,400  500에서 이미 넘을 때 내려가 찾는다
// 필요: -e CHANNEL=방송 중 채널 ID -e PERF_PASSWORD=... (회원은 donation-prepare.js가 만든다). 실행은 perf/donation-run.sh가 한다
import http from 'k6/http'
import exec from 'k6/execution'
import { Counter } from 'k6/metrics'
import { NGINX, MEMBERS, PASSWORD, memberEmail, memberIp, params, sessionOf, inBatches, uuid, outcomeOf } from './donation-common.js'

const MODE = __ENV.MODE || 'target'
const RATE = Number(__ENV.RATE || 100)
const CHANNEL = Number(__ENV.CHANNEL)
if (!CHANNEL) throw new Error('CHANNEL이 필요하다 (-e CHANNEL=방송 중 채널 ID)')
const STEPS = (__ENV.STEPS || '500,600,700,800,900').split(',').map(Number)
const WARMUP_SECONDS = 30
const STEP_SECONDS = 60
const DONATION = 100
// 1인 최대 후원 수 × 100보다 넉넉히: target 3분 500/s = 45건, steps 500~900 60초씩 = 105건
const CHARGE = MODE === 'target' ? 10_000 : 20_000

const unexpectedFailures = new Counter('unexpected_failures')
const donationResponses = new Counter('donation_responses')

function constantRate(rate, seconds, startSeconds) {
  return {
    executor: 'constant-arrival-rate',
    rate,
    timeUnit: '1s',
    duration: `${seconds}s`,
    startTime: `${startSeconds}s`,
    // 응답이 1초까지 늘어도 목표 속도를 낼 만큼. 모자라면 dropped_iterations로 드러난다
    preAllocatedVUs: Math.min(Math.max(20, rate), 1000),
    maxVUs: rate * 2,
  }
}

function scenarios() {
  const result = { warmup: constantRate(50, WARMUP_SECONDS, 0) }
  if (MODE === 'target') {
    result.target = constantRate(RATE, 180, WARMUP_SECONDS)
    return result
  }
  STEPS.forEach((rate, i) => {
    result[`s${rate}`] = constantRate(rate, STEP_SECONDS, WARMUP_SECONDS + i * STEP_SECONDS)
  })
  return result
}

// k6는 기준을 건 하위 지표만 요약에 남긴다. 시나리오별 수치를 남기려고 항상 참인 기준을 건다
const OUTCOMES = ['201', 'POINT_INSUFFICIENT', 'POINT_RATE_LIMITED', 'POINT_REQUEST_IN_PROGRESS', 'DONATION_NOT_LIVE', '429', '500', '502', '503', '504', '0']
function recordScenario(t, s) {
  t[`http_req_duration{scenario:${s}}`] = ['p(99)>=0']
  t[`http_reqs{scenario:${s}}`] = ['count>=0']
  t[`dropped_iterations{scenario:${s}}`] = ['count>=0']
  t[`unexpected_failures{scenario:${s}}`] = ['count>=0']
  for (const o of OUTCOMES) t[`donation_responses{scenario:${s},outcome:${o}}`] = ['count>=0']
}

function thresholds() {
  const t = {}
  recordScenario(t, 'warmup')
  if (MODE === 'target') {
    recordScenario(t, 'target')
    // 합격 기준(#81, 사양 8절 — 측정 전에 정함): p95 ≤ 300ms, 보유 포인트 부족 외 실패 0건.
    // 원장 합 = 잔액은 k6 밖에서 perf/donation-verify.sql로
    t['http_req_duration{scenario:target}'] = ['p(95)<=300']
    t['unexpected_failures{scenario:target}'] = ['count==0']
    // 측정 유효 조건: 목표 속도를 냈다
    t['dropped_iterations{scenario:target}'] = ['count==0']
    return t
  }
  for (const rate of STEPS) recordScenario(t, `s${rate}`)
  return t
}

export const options = {
  scenarios: scenarios(),
  thresholds: thresholds(),
  summaryTrendStats: ['avg', 'min', 'med', 'p(95)', 'p(99)', 'max'],
  setupTimeout: '15m',
  // setup의 로그인·충전은 판정·집계에 넣지 않는다(위 기준은 모두 scenario 태그로 거른다)
}

// 회원 2,000명 로그인 + 충전 1번. 세션은 Redis라 두 서버가 같이 쓴다
export function setup() {
  const logins = []
  for (let i = 0; i < MEMBERS; i++) {
    logins.push({
      method: 'POST',
      url: `${NGINX}/api/auth/login`,
      body: JSON.stringify({ email: memberEmail(i), password: PASSWORD }),
      params: params({ ip: memberIp(i) }),
    })
  }
  const cookies = inBatches(logins, 20, [200], '로그인').map(sessionOf)
  const charges = cookies.map((cookie, i) => ({
    method: 'POST',
    url: `${NGINX}/api/me/points/charges`,
    body: JSON.stringify({ amount: CHARGE }),
    params: params({ cookie, ip: memberIp(i), key: uuid() }),
  }))
  inBatches(charges, 20, [201], '충전')
  // 자원 표본(stats.csv·locks.csv)에서 setup 구간을 가르는 시각
  console.log(`setup done ${new Date().toISOString()}`)
  return { cookies }
}

// 회원을 차례로 돌린다(반복 번호 mod 2,000). 무작위면 1분 30회를 넘는 회원이 확률적으로 생겨 429가 섞인다
export default function (data) {
  const i = exec.scenario.iterationInTest % MEMBERS
  const res = http.post(
    `${NGINX}/api/channels/${CHANNEL}/donations`,
    JSON.stringify({ amount: DONATION, message: '' }),
    params({ cookie: data.cookies[i], ip: memberIp(i), key: uuid() }),
  )
  const outcome = outcomeOf(res)
  donationResponses.add(1, { outcome })
  if (outcome !== '201' && outcome !== 'POINT_INSUFFICIENT') unexpectedFailures.add(1)
}

export function handleSummary(data) {
  // setup이 돌려준 세션 쿠키를 결과 파일(커밋한다)에 남기지 않는다
  delete data.setup_data
  const out = {}
  if (__ENV.OUT) out[__ENV.OUT] = JSON.stringify(data, null, 2)
  out.stdout = textSummary(data)
  return out
}

// 시나리오별 한 줄 요약 + 응답 종류(channel-poll.js와 같은 모양)
function textSummary(data) {
  const m = data.metrics
  const names = MODE === 'target' ? ['warmup', 'target'] : ['warmup', ...STEPS.map((r) => `s${r}`)]
  const lines = ['scenario  reqs  rps  p50  p95  p99  max  unexpected  dropped  outcomes']
  for (const s of names) {
    const d = m[`http_req_duration{scenario:${s}}`]
    if (!d) continue
    const reqs = m[`http_reqs{scenario:${s}}`]?.values.count ?? 0
    const secs = s === 'warmup' ? WARMUP_SECONDS : s === 'target' ? 180 : STEP_SECONDS
    const unexpected = m[`unexpected_failures{scenario:${s}}`]?.values.count ?? 0
    const dropped = m[`dropped_iterations{scenario:${s}}`]?.values.count ?? 0
    const outcomes = OUTCOMES.map((o) => [o, m[`donation_responses{scenario:${s},outcome:${o}}`]?.values.count ?? 0])
      .filter(([, c]) => c > 0).map(([o, c]) => `${o}=${c}`).join(',')
    const v = d.values
    lines.push([s, reqs, (reqs / secs).toFixed(1), v.med.toFixed(1), v['p(95)'].toFixed(1), v['p(99)'].toFixed(1),
      v.max.toFixed(1), unexpected, dropped, outcomes].join('  '))
  }
  const failed = Object.entries(m).filter(([, v]) => v.thresholds && Object.values(v.thresholds).some((t) => !t.ok))
  lines.push(failed.length ? `thresholds FAILED: ${failed.map(([k]) => k).join(', ')}` : 'thresholds ok')
  return lines.join('\n') + '\n'
}
