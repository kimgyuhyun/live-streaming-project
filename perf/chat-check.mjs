// chat-run.sh가 회차 결과(summary.json)를 읽는 곳(#70). 못 읽거나 값이 없으면 기본값으로 넘어가지 않고 실패한다.
//   node perf/chat-check.mjs value <summary.json> <지표> <통계>   값 하나를 찍는다
//   node perf/chat-check.mjs check <summary.json>                 도구 유효성. 진행 로그에 붙일 한 줄을 찍는다
// 종료 코드: 0 정상, 1 결과를 못 읽음(파일·지표·값·계획 없음), 2 도구 문제(생성기 쪽 — 실행 전체를 멈춘다)
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'

// 보내기 타이머 지연 p99 한도(측정 전 계획 변경, 2026-12-02). 드라이런 2차 최대 224ms(s56)의 약 2배,
// 생성기가 밀렸던 드라이런 1차(3,947ms)보다 한참 아래. 판정에서 빠지는 워밍업 구간에는 걸지 않고 기록만 한다
// (연결 램프 직후라 생성기가 가장 바쁘다 — 2000×50 1회차 워밍업 p99 1,713ms, 측정 구간 332ms)
const SEND_LAG_P99_LIMIT_MS = 500

function fail(message) {
  console.error(`READ FAILED: ${message}`)
  process.exit(1)
}

function load(file) {
  let text
  try {
    text = readFileSync(resolve(file), 'utf8')
  } catch (e) {
    fail(`${file}: ${e.code || e.message}`)
  }
  try {
    return JSON.parse(text)
  } catch (e) {
    fail(`${file}: JSON이 아니다 (${e.message})`)
  }
}

function value(summary, file, name, stat) {
  const v = summary.metrics?.[name]?.values?.[stat]
  if (typeof v !== 'number' || Number.isNaN(v)) fail(`${file}: ${name} ${stat} 없음`)
  return v
}

const [command, file, ...rest] = process.argv.slice(2)
const summary = load(file)

if (command === 'value') {
  console.log(value(summary, file, rest[0], rest[1]))
} else if (command === 'check') {
  const plan = summary.plan
  if (!plan || !Array.isArray(plan.phases) || typeof plan.conns !== 'number') fail(`${file}: plan 없음`)
  const problems = []
  const connectFailed = value(summary, file, 'ws_connect_failed', 'count')
  if (connectFailed > 0) problems.push(`ws_connect_failed=${connectFailed}`)
  const parts = []
  for (const p of plan.phases) {
    const skipped = value(summary, file, `chat_send_skipped{phase:${p.name}}`, 'count')
    const rejected = value(summary, file, `chat_send_rejected{phase:${p.name}}`, 'count')
    const lag = value(summary, file, `k6_send_lag_ms{phase:${p.name}}`, 'p(99)')
    const sent = value(summary, file, `chat_sent{phase:${p.name}}`, 'count')
    const received = value(summary, file, `chat_delivery_ms{phase:${p.name}}`, 'count')
    // 보낼 시각이 정해져 있으니 보낸 수는 계획과 정확히 같아야 한다(ws.send는 응답을 기다리지 않는다 — 덜 보냈으면 생성기 문제)
    if (sent !== p.planned) problems.push(`${p.name} sent=${sent}/${p.planned}`)
    if (skipped > 0) problems.push(`${p.name} skipped=${skipped}`)
    if (rejected > 0) problems.push(`${p.name} rejected=${rejected}`)
    if (p.name !== 'warmup' && lag > SEND_LAG_P99_LIMIT_MS) problems.push(`${p.name} send_lag_p99=${lag}`)
    // 받은 비율은 서버 유실일 수도 있어 기록만 한다(받은 쪽 구간은 sentAt 기준이라 경계에서 조금 어긋난다)
    const ratio = sent > 0 ? (received / (sent * plan.conns)) * 100 : 0
    parts.push(`${p.name}:sent=${sent}/${p.planned},recv=${ratio.toFixed(1)}%,skipped=${skipped},lag99=${Math.round(lag)}`)
  }
  const closes = value(summary, file, 'ws_unexpected_close', 'count')
  const steps = value(summary, file, 'clock_steps', 'count')
  const stepMin = steps > 0 ? Math.round(value(summary, file, 'clock_step_ms', 'min')) : 0
  const stepMax = steps > 0 ? Math.round(value(summary, file, 'clock_step_ms', 'max')) : 0
  parts.push(`unexpected_close=${closes} clock_steps=${steps}(${stepMin}~${stepMax}ms)`)
  console.log(`${parts.join(' ')}${problems.length ? ` TOOL PROBLEM: ${problems.join(', ')}` : ''}`)
  process.exit(problems.length ? 2 : 0)
} else {
  fail(`알 수 없는 명령 ${command}`)
}
