// diag-a.csv·diag-b.csv(perf/donation-diag.sql 출력)의 차이를 사람이 읽는 요약으로 낸다(#97 진단)
import fs from 'node:fs'
const dir = process.argv[2]
const parse = (file) => {
  const out = {}; let sec = null, head = null
  for (const line of fs.readFileSync(`${dir}/${file}`, 'utf8').split(/\r?\n/)) {
    if (line.startsWith('### ')) { sec = line.slice(4).trim(); out[sec] = []; head = null; continue }
    if (!sec || !line.trim()) continue
    const cols = line.split(',')
    if (!head) { head = cols.map(c => c.trim().toLowerCase()); continue }
    out[sec].push(Object.fromEntries(head.map((h, i) => [h, (cols[i] ?? '').trim()])))
  }
  return out
}
const a = parse('diag-a.csv'), b = parse('diag-b.csv')
const delta = (sec, key, val) => {
  const before = new Map(a[sec].map(r => [key(r), r]))
  return b[sec].map(r => ({ r, d: Number(r[val]) - Number(before.get(key(r))?.[val] ?? 0) }))
}
const t = (s) => fs.readFileSync(`${dir}/${s}`, 'utf8').trim()
const secs = (new Date(t('diag-b.time')) - new Date(t('diag-a.time'))) / 1000
console.log(`window ${t('diag-a.time')} ~ ${t('diag-b.time')} (${secs}s)`)

const tm = Object.fromEntries(delta('time', r => r.stat_name, 'value').map(({ r, d }) => [r.stat_name, d]))
console.log('\n# 시간 모델(초, 구간 차이)')
for (const k of ['DB time', 'DB CPU', 'background cpu time', 'sql execute elapsed time', 'PL/SQL execution elapsed time', 'parse time elapsed', 'hard parse elapsed time'])
  console.log(`${k}: ${(tm[k] / 1e6).toFixed(1)}`)
console.log(`Oracle CPU 합(DB CPU + background) / 구간: ${(((tm['DB CPU'] + tm['background cpu time']) / 1e6) / secs * 100).toFixed(0)}%`)

const sql = delta('sql', r => r.sql_id, 'cpu_time').filter(x => x.d > 0)
const before = new Map(a.sql.map(r => [r.sql_id, r]))
const sqlCpu = sql.reduce((s, x) => s + x.d, 0)
console.log(`\n# SQL별 CPU 상위 15(구간 차이). SQL CPU 합 ${(sqlCpu / 1e6).toFixed(1)}s — PL/SQL 블록과 그 안의 SQL이 겹쳐 세지므로 몫의 합은 100%를 넘는다`)
console.log('cpu_s | 몫 | 실행 | 실행당_cpu_us | 실행당_경과_us | 실행당_buffer_gets | sql_id | sql_text')
for (const { r, d } of sql.sort((x, y) => y.d - x.d).slice(0, 15)) {
  const p = before.get(r.sql_id) ?? {}
  const ex = Number(r.executions) - Number(p.executions ?? 0)
  const el = Number(r.elapsed_time) - Number(p.elapsed_time ?? 0)
  const bg = Number(r.buffer_gets) - Number(p.buffer_gets ?? 0)
  console.log([(d / 1e6).toFixed(2), `${(d / (tm['DB CPU'] || 1) * 100).toFixed(0)}%`, ex, ex ? Math.round(d / ex) : '-', ex ? Math.round(el / ex) : '-', ex ? (bg / ex).toFixed(1) : '-', r.sql_id, r.sql_text].join(' | '))
}

const ev = delta('event', r => r.event, 'time_waited_micro').filter(x => x.d > 0)
const evWaits = new Map(delta('event', r => r.event, 'total_waits').map(({ r, d }) => [r.event, d]))
console.log('\n# 대기 이벤트 상위 10(Idle 제외, 구간 차이)')
console.log('wait_class | event | 건 | 초')
for (const { r, d } of ev.sort((x, y) => y.d - x.d).slice(0, 10)) console.log([r.wait_class, r.event, evWaits.get(r.event), (d / 1e6).toFixed(1)].join(' | '))
const byClass = {}; for (const { r, d } of ev) byClass[r.wait_class] = (byClass[r.wait_class] ?? 0) + d
console.log('class 합: ' + Object.entries(byClass).sort((x, y) => y[1] - x[1]).map(([k, v]) => `${k} ${(v / 1e6).toFixed(1)}s`).join(', '))

console.log('\n# 통계(구간 차이)')
for (const { r, d } of delta('stat', r => r.name, 'value')) console.log(`${r.name}: ${d} (${(d / secs).toFixed(1)}/s)`)
