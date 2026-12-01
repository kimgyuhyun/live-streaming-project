import type { HistoryMonth } from '../api/pointHistory.ts'

const KOREAN_MONTH = new Intl.DateTimeFormat('en-US', { timeZone: 'Asia/Seoul', year: 'numeric', month: 'numeric' })

export const HISTORY_DATE = new Intl.DateTimeFormat('ko-KR', {
  timeZone: 'Asia/Seoul',
  year: 'numeric', month: 'numeric', day: 'numeric',
  hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23',
})

export function currentHistoryMonth(): HistoryMonth {
  const [month, year] = KOREAN_MONTH.format(new Date()).split('/').map(Number)
  return { year, month }
}
