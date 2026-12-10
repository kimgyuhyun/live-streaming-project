import type { LiveAnalyticsBroadcast } from '../api/liveAnalytics.ts'

const CSV_HEADER = '시작,종료,길이,후원 건수,후원 합계(포인트),최대 동시 시청자,평균 동시 시청자,시청 시간,채팅 참여자'
export const ONGOING = '진행 중'

export function formatDuration(seconds: number): string {
  const hours = Math.floor(seconds / 3600)
  const minutes = Math.floor(seconds / 60) % 60
  return [hours, minutes, seconds % 60].map((part) => String(part).padStart(2, '0')).join(':')
}

export function liveAnalyticsCsv(broadcasts: LiveAnalyticsBroadcast[]): string {
  const rows = broadcasts.map((row) => [
    row.startedAt,
    row.endedAt ?? ONGOING,
    formatDuration(row.durationSeconds),
    row.donationCount,
    row.donationPoints,
    row.peakViewers,
    row.averageViewers,
    row.watchSeconds === null ? '' : formatDuration(row.watchSeconds),
    row.chatParticipants,
  ].join(','))
  return '\uFEFF' + [CSV_HEADER, ...rows].join('\r\n')
}
