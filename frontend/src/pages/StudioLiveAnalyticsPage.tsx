import { useEffect, useState } from 'react'
import { errorMessage } from '../api/client.ts'
import { fetchLiveAnalytics, type LiveAnalyticsBroadcast, type LiveAnalyticsResponse } from '../api/liveAnalytics.ts'
import { type DateRange, liveAnalyticsDefaultRange } from './analyticsRange.ts'
import { formatDuration, liveAnalyticsCsv, ONGOING } from './liveAnalyticsCsv.ts'
import { AnalyticsHeader, EmptyTable, StatGrid, type AnalyticsTableRow, type Stat } from './StudioAnalytics.tsx'
import styles from './StudioAnalytics.module.css'

const COLUMNS = [
  '영상',
  '재생수',
  '총 시청자',
  '최대 동시 시청자',
  '평균 동시 시청자',
  '총 시청 시간',
  '평균 시청 지속 시간',
  '채팅 참여',
  '후원',
]

function stats(data: LiveAnalyticsResponse | undefined): Stat[] {
  // 응답이 오기 전에는 0이다. 온 뒤에는 0(세었더니 없음)과 '-'(값이 없음)를 구분한다
  const chatPercent = data ? formatMetric(data.chatPercent, formatPercent) : '0%'
  return [
    { label: '진행한 라이브', value: formatNumber(data?.broadcastCount ?? 0), unit: '개' },
    { label: '라이브 시간', value: formatDuration(data?.totalSeconds ?? 0) },
    countStat('재생수', data ? data.plays : 0, '회'),
    { ...countStat('시청자수', data ? data.viewers : 0), sub: '방송별 합계' },
    { label: '시청 시간', value: formatMetric(data ? data.watchSeconds : 0, formatDuration) },
    countStat('최대 동시 시청자', data ? data.peakViewers : 0),
    countStat('평균 동시 시청자', data ? data.averageViewers : 0),
    countStat('평균 시청 지속률', data ? data.retentionPercent : 0, '%'),
    countStat('채팅 참여자', data ? data.chatParticipants : 0, `명 (${chatPercent})`),
    {
      label: '후원',
      sub: `총 ${formatNumber(data?.donationCount ?? 0)}건`,
      value: formatNumber(data?.donationPoints ?? 0),
      unit: '포인트',
    },
  ]
}

function formatNumber(value: number): string {
  return value.toLocaleString('ko-KR')
}

function formatMetric(value: number | null, format = formatNumber): string {
  return value === null ? '-' : format(value)
}

function formatPercent(value: number): string {
  return `${formatNumber(value)}%`
}

function countStat(label: string, value: number | null, unit = '명'): Stat {
  return { label, value: formatMetric(value), unit: value === null ? undefined : unit }
}

function broadcastTime(value: string) {
  return <time dateTime={value}>{new Date(value).toLocaleString('ko-KR')}</time>
}

function broadcastRow(row: LiveAnalyticsBroadcast): AnalyticsTableRow {
  return {
    id: row.broadcastId,
    cells: [
      <>
        {broadcastTime(row.startedAt)} {'~'} {row.endedAt === null ? ONGOING : broadcastTime(row.endedAt)}
        <br />
        {formatDuration(row.durationSeconds)}
      </>,
      formatMetric(row.plays),
      formatMetric(row.viewers),
      formatMetric(row.peakViewers),
      formatMetric(row.averageViewers),
      formatMetric(row.watchSeconds, formatDuration),
      formatMetric(row.averageWatchSeconds, formatDuration),
      formatMetric(row.chatParticipants),
      `${formatNumber(row.donationCount)}건 · ${formatNumber(row.donationPoints)}포인트`,
    ],
  }
}

function downloadCsv({ from, to }: DateRange, broadcasts: LiveAnalyticsBroadcast[]) {
  const url = URL.createObjectURL(new Blob([liveAnalyticsCsv(broadcasts)], { type: 'text/csv;charset=utf-8' }))
  const link = document.createElement('a')
  link.href = url
  link.download = `live-analytics_${from}_${to}.csv`
  document.body.append(link)
  link.click()
  link.remove()
  setTimeout(() => URL.revokeObjectURL(url), 0)
}

// 스튜디오 > 분석 > 라이브 분석
function StudioLiveAnalyticsPage() {
  const [initialRange] = useState(() => liveAnalyticsDefaultRange(new Date()))
  const [range, setRange] = useState(initialRange)
  const [result, setResult] = useState<{ range: DateRange; data: LiveAnalyticsResponse }>()
  const [error, setError] = useState<string>()

  useEffect(() => {
    const controller = new AbortController()
    const { signal } = controller

    // Strict Mode의 첫 마운트가 정리된 뒤 실제 요청을 보낸다.
    queueMicrotask(() => {
      if (signal.aborted) return
      void fetchLiveAnalytics(range, signal).then(
        (data) => { if (!signal.aborted) setResult({ range, data }) },
        (reason: unknown) => { if (!signal.aborted) setError(errorMessage(reason)) },
      )
    })
    return () => controller.abort()
  }, [range])

  function query(selected: DateRange) {
    setError(undefined)
    setRange({ ...selected })
  }

  const emptyText = result
    ? '라이브 방송이 없습니다.'
    : error ? '라이브 방송을 조회하지 못했습니다.' : <span role="status">라이브 방송을 불러오는 중입니다.</span>

  return (
    <div className={styles.page}>
      <AnalyticsHeader
        title="라이브 스트리밍 분석"
        initialRange={initialRange}
        onQuery={query}
        onDownload={result && (() => downloadCsv(result.range, result.data.broadcasts))}
      />
      <div className={styles.card}>
        {error && <p role="alert">{error}</p>}
        <StatGrid stats={stats(result?.data)} />
        <EmptyTable
          label="라이브 방송 목록"
          columns={COLUMNS}
          emptyText={emptyText}
          rows={result?.data.broadcasts.map(broadcastRow)}
        />
      </div>
    </div>
  )
}

export default StudioLiveAnalyticsPage
