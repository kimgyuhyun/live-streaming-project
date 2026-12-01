import { useInfiniteQuery, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { useOutletContext } from 'react-router'
import type { MemberResponse } from '../api/members.ts'
import { fetchReceivedDonations, fetchStudioEarnings, type HistoryMonth } from '../api/pointHistory.ts'
import HistoryMonthPicker from './HistoryMonthPicker.tsx'
import styles from './MyPointsPage.module.css'
import { currentHistoryMonth, HISTORY_DATE } from './historyDates.ts'

const COLUMNS = ['후원일시', '후원자 닉네임', '포인트', '메시지']

function donationsKey(memberId: number, { year, month }: HistoryMonth) {
  return ['studio-donations', memberId, year, month]
}

function StudioDonationsPage() {
  const { id, role } = useOutletContext<MemberResponse>()
  const [initialPeriod] = useState(currentHistoryMonth)
  const [period, setPeriod] = useState(initialPeriod)
  const queryClient = useQueryClient()
  const earnings = useQuery({
    queryKey: ['studio-earnings', id],
    queryFn: ({ signal }) => fetchStudioEarnings(signal),
    enabled: role === 'STREAMER',
    retry: false,
  })
  const history = useInfiniteQuery({
    queryKey: donationsKey(id, period),
    queryFn: ({ pageParam, signal }) => fetchReceivedDonations(period, pageParam, signal),
    enabled: role === 'STREAMER',
    initialPageParam: undefined as number | undefined,
    getNextPageParam: (page) => page.hasMore ? page.items.at(-1)?.id : undefined,
    retry: false,
  })

  if (role !== 'STREAMER') return <p>스트리머만 쓸 수 있습니다</p>

  const rows = history.data?.pages.flatMap((page) => page.items) ?? []

  function selectMonth(next: HistoryMonth) {
    queryClient.removeQueries({ queryKey: donationsKey(id, next), exact: true, type: 'inactive' })
    setPeriod(next)
  }

  return (
    <div className={styles.page}>
      <h1 className={styles.title}>후원 내역</h1>
      <div className={styles.panel}>
        <section className={styles.card} aria-label="적립 포인트">
          <p className={styles.balanceLabel}>
            적립 포인트
            <strong className={styles.balance}>
              {earnings.data === undefined ? '-' : `${earnings.data.earnedPoints.toLocaleString('ko-KR')}P`}
            </strong>
          </p>
          {earnings.isError && <p role="alert">적립 포인트를 불러오지 못했습니다.</p>}
        </section>
        <div className={styles.history}>
          <HistoryMonthPicker currentYear={initialPeriod.year} period={period} onChange={selectMonth} />
          <div className={styles.tableWrap}>
            <table className={styles.table} aria-label="받은 후원 내역">
              <thead>
                <tr>
                  {COLUMNS.map((column) => <th key={column} scope="col">{column}</th>)}
                </tr>
              </thead>
              <tbody>
                {rows.map((item) => (
                  <tr key={item.id} className={styles.historyRow}>
                    <td><time dateTime={item.donatedAt}>{HISTORY_DATE.format(new Date(item.donatedAt))}</time></td>
                    <td className={styles.historyText}>{item.donorNickname}</td>
                    <td className={styles.historyAmount}>{item.amount.toLocaleString('ko-KR')}P</td>
                    <td className={styles.historyText}>{item.message ?? '-'}</td>
                  </tr>
                ))}
                {rows.length === 0 && (
                  <tr>
                    <td className={styles.emptyCell} colSpan={COLUMNS.length}>
                      {history.isPending ? <span role="status">내역을 불러오는 중입니다.</span>
                        : history.isError ? <span role="alert">내역을 불러오지 못했습니다.</span>
                          : '받은 후원 내역이 없습니다.'}
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>
          {history.isFetchNextPageError && <p className={styles.historyError} role="alert">다음 내역을 불러오지 못했습니다.</p>}
          {history.hasNextPage && (
            <button
              className={styles.moreButton}
              type="button"
              disabled={history.isFetching}
              onClick={() => history.fetchNextPage({ cancelRefetch: false })}
            >
              더 보기
            </button>
          )}
        </div>
      </div>
    </div>
  )
}

export default StudioDonationsPage
