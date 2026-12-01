// 사양 재현 기준 1·2·3을 Spring 두 대에 절반씩 나눠 동시에 보낸다(#81 AC 1). 기대값은 thresholds에 박았다(측정 전에 정함).
//   1(B안 — 횟수 제한 1분 30회 때문에 사양의 보유 5,000 대신 2,000): 100포인트 후원 100건 → 성공 20, 부족 10, 횟수 제한 70, 보유 0
//   2: 보유 990,000에서 10,000 충전 10건 → 성공 1(나머지 상한), 보유 1,000,000
//   3: 보유 5,000에서 같은 키 100포인트 후원 100건 → 후원 1건(201은 모두 같은 donationId), 나머지는 처리 중(409)
// 원장 줄 수는 실행 뒤 perf/donation-repro-check.sql로 본다. 필요: -e CHANNEL -e PERF_PASSWORD. 실행은 perf/donation-run.sh
import http from 'k6/http'
import { sleep } from 'k6'
import { Counter, Gauge } from 'k6/metrics'
import { SPRINGS, PASSWORD, reproEmail, params, sessionOf, uuid, outcomeOf } from './donation-common.js'

const CHANNEL = Number(__ENV.CHANNEL)
if (!CHANNEL) throw new Error('CHANNEL이 필요하다 (-e CHANNEL=방송 중 채널 ID)')

const responses = new Counter('repro_responses')
const distinctDonations = new Counter('repro3_distinct_donations')
const balance = new Gauge('repro_balance')

export const options = {
  iterations: 1,
  vus: 1,
  setupTimeout: '3m',
  // 100건을 한 번에 보낸다(기본은 호스트당 6개씩)
  batch: 100,
  batchPerHost: 100,
  thresholds: {
    'repro_responses{repro:1,outcome:201}': ['count==20'],
    'repro_responses{repro:1,outcome:POINT_INSUFFICIENT}': ['count==10'],
    'repro_responses{repro:1,outcome:POINT_RATE_LIMITED}': ['count==70'],
    'repro_balance{repro:1}': ['value==0'],
    'repro_responses{repro:2,outcome:201}': ['count==1'],
    'repro_responses{repro:2,outcome:POINT_BALANCE_LIMIT}': ['count==9'],
    'repro_balance{repro:2}': ['value==1000000'],
    'repro3_distinct_donations': ['count==1'],
    // 201(첫 결과 재생 포함)과 처리 중 409 말고는 없어야 한다
    'repro_responses{repro:3,outcome:other}': ['count==0'],
    'repro_balance{repro:3}': ['value==4900'],
    // 요약에 남기려는 항상 참인 기준
    'repro_responses{repro:3,outcome:201}': ['count>=0'],
    'repro_responses{repro:3,outcome:POINT_REQUEST_IN_PROGRESS}': ['count>=0'],
  },
}

const server = (j) => SPRINGS[j % 2]

function post(base, path, body, cookie, key) {
  return { method: 'POST', url: `${base}${path}`, body: JSON.stringify(body), params: params({ cookie, key }) }
}

function charge(cookie, amount, j) {
  const res = http.post(`${server(j)}/api/me/points/charges`, JSON.stringify({ amount }), params({ cookie, key: uuid() }))
  if (res.status !== 201) throw new Error(`준비 충전 실패: HTTP ${res.status} ${res.body}`)
}

// 재현 회원 로그인 + 시작 보유 만들기. 준비 충전도 횟수 제한에 들어가므로 61초 기다려 창을 비운다
export function setup() {
  const login = (n) => sessionOf(http.post(`${SPRINGS[0]}/api/auth/login`,
    JSON.stringify({ email: reproEmail(n), password: PASSWORD }), params()))
  const cookies = [null, login(1), login(2), login(3)]
  charge(cookies[1], 2_000, 0)
  for (let j = 0; j < 9; j++) charge(cookies[2], 100_000, j)
  charge(cookies[2], 90_000, 1)
  charge(cookies[3], 5_000, 0)
  // 마지막 준비 충전에서 65초를 시계로 잰다. sleep(61)만 두었을 때 첫 충전이 서버의 1분 창에 남아(Redis에서 59.4초 간격으로 확인)
  // 재현 1의 처리 대상이 30이 아니라 29건이 됐다
  const charged = Date.now()
  while (Date.now() - charged < 65_000) sleep(1)
  return { cookies }
}

function record(repro, results, known) {
  for (const res of results) {
    const outcome = outcomeOf(res)
    responses.add(1, { repro: String(repro), outcome: known.includes(outcome) ? outcome : 'other' })
  }
}

function recordBalance(repro, cookie) {
  const res = http.get(`${SPRINGS[0]}/api/me/points`, params({ cookie }))
  balance.add(JSON.parse(res.body).balance, { repro: String(repro) })
}

export default function ({ cookies }) {
  const donate = `/api/channels/${CHANNEL}/donations`

  const r1 = http.batch(Array.from({ length: 100 }, (_, j) =>
    post(server(j), donate, { amount: 100, message: '' }, cookies[1], uuid())))
  record(1, r1, ['201', 'POINT_INSUFFICIENT', 'POINT_RATE_LIMITED'])
  recordBalance(1, cookies[1])

  const r2 = http.batch(Array.from({ length: 10 }, (_, j) =>
    post(server(j), '/api/me/points/charges', { amount: 10_000 }, cookies[2], uuid())))
  record(2, r2, ['201', 'POINT_BALANCE_LIMIT'])
  recordBalance(2, cookies[2])

  const key = uuid()
  const r3 = http.batch(Array.from({ length: 100 }, (_, j) =>
    post(server(j), donate, { amount: 100, message: '' }, cookies[3], key)))
  record(3, r3, ['201', 'POINT_REQUEST_IN_PROGRESS'])
  new Set(r3.filter((r) => r.status === 201).map((r) => JSON.parse(r.body).donationId))
    .forEach(() => distinctDonations.add(1))
  recordBalance(3, cookies[3])
}

export function handleSummary(data) {
  // setup이 돌려준 세션 쿠키를 결과 파일(커밋한다)에 남기지 않는다
  delete data.setup_data
  const out = {}
  if (__ENV.OUT) out[__ENV.OUT] = JSON.stringify(data, null, 2)
  const lines = Object.entries(data.metrics)
    .filter(([k]) => k.includes('{') || k === 'repro3_distinct_donations')
    .filter(([k]) => k.startsWith('repro'))
    .map(([k, v]) => `${k} = ${v.values.count ?? v.values.value} ${Object.values(v.thresholds || {}).every((t) => t.ok) ? 'ok' : 'FAILED'}`)
  out.stdout = lines.join('\n') + '\n'
  return out
}
