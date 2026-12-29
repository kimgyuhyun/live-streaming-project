import { useInfiniteQuery, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { useOutletContext } from 'react-router'
import type { MemberResponse } from '../api/members.ts'
import {
  fetchMonthlyDonations,
  fetchReceivedDonations,
  fetchStudioEarnings,
  type HistoryMonth,
  type MonthlyDonationItem,
} from '../api/pointHistory.ts'
import HelpTip from '../components/HelpTip.tsx'
import { DownloadIcon } from '../components/icons.tsx'
import { downloadCsv } from './downloadCsv.ts'
import HistoryMonthPicker from './HistoryMonthPicker.tsx'
import { currentHistoryMonth, HISTORY_DATE } from './historyDates.ts'
import points from './MyPointsPage.module.css'
import analytics from './StudioAnalytics.module.css'
import { PrivateValue, RevenueHeader, YearQuery } from './StudioRevenue.tsx'
import styles from './StudioRevenue.module.css'

type Tab = 'summary' | 'detail'

const TABS: { value: Tab; label: string }[] = [
  { value: 'summary', label: '요약내역' },
  { value: 'detail', label: '상세내역' },
]

const DETAIL_COLUMNS = ['후원일시', '후원자 닉네임', '포인트', '메시지']

// 후원과 적립이 한 번에 처리되므로 받은 후원은 모두 적립이 끝난 것이다
const PAID = '적립 완료'

function donationsKey(memberId: number, { year, month }: HistoryMonth) {
  return ['studio-donations', memberId, year, month]
}

function formatPoints(value: number) {
  return `${value.toLocaleString('ko-KR')}P`
}

function summaryCsv(rows: MonthlyDonationItem[]) {
  return '\uFEFF' + [
    '월,후원 받은 횟수,총 후원 금액(포인트),총 후원 수익(포인트),지급 상태',
    ...rows.map(({ month, count, points: total }) => [`${month}월`, count, total, total, PAID].join(',')),
  ].join('\r\n')
}

// 스튜디오 > 수익 관리 > 후원 수익
function StudioDonationsPage() {
  const { id, role } = useOutletContext<MemberResponse>()
  const [current] = useState(currentHistoryMonth)
  const [tab, setTab] = useState<Tab>('summary')
  const [year, setYear] = useState(current.year)
  const [period, setPeriod] = useState(current)
  const [shown, setShown] = useState(false)
  const monthly = useQuery({
    queryKey: ['studio-monthly-donations', id, year],
    queryFn: ({ signal }) => fetchMonthlyDonations(year, signal),
    enabled: role === 'STREAMER',
    retry: false,
  })

  if (role !== 'STREAMER') return <p>스트리머만 쓸 수 있습니다</p>

  // 다시 조회하다 실패하면 전에 읽은 값이 남는다. 새로 조회한 값으로 보이지 않게 비운다
  const months = monthly.isError ? undefined : monthly.data?.items

  function query(next: number) {
    if (next === year) void monthly.refetch()
    else setYear(next)
  }

  return (
    <div className={analytics.page}>
      <RevenueHeader title="후원 수익" shown={shown} onShownChange={setShown} />
      <div className={analytics.card}>
        <div className={styles.tabRow}>
          <div className={styles.tabs} role="tablist" aria-label="후원 수익">
            {TABS.map(({ value, label }) => (
              <button
                key={value}
                className={`${styles.tab} ${tab === value ? styles.tabActive : ''}`}
                type="button"
                role="tab"
                aria-selected={tab === value}
                onClick={() => setTab(value)}
              >
                {label}
              </button>
            ))}
          </div>
          {/* 탭을 옮겨도 고른 연도가 남게 숨기기만 한다 */}
          <div className={`${analytics.controls} ${styles.tabControls}`} hidden={tab !== 'summary'}>
            <YearQuery currentYear={current.year} onQuery={query} />
            <button
              className={analytics.secondaryButton}
              type="button"
              disabled={months === undefined}
              onClick={() => months && downloadCsv(`donation-revenue_${year}.csv`, summaryCsv(months))}
            >
              <DownloadIcon className={analytics.buttonIcon} />
              다운로드
            </button>
          </div>
        </div>
        {tab === 'summary' ? (
          <div className={styles.panel} role="tabpanel" aria-label="요약내역">
            <div className={styles.intro}>
              <h2 className={styles.introTitle}>{year}년 후원 수익</h2>
              <ul className={points.notes}>
                <li>후원 수익은 후원받은 포인트 전액이며, 수수료를 떼지 않습니다.</li>
                <li>후원을 받으면 바로 반영됩니다.</li>
              </ul>
            </div>
            <div className={`${points.tableWrap} ${styles.summaryWrap}`}>
              <table className={points.table} aria-label={`${year}년 월별 후원 수익`}>
                <thead>
                  <tr>
                    <th scope="col">월</th>
                    <th scope="col">후원 받은 횟수</th>
                    <th scope="col">총 후원 금액</th>
                    <th scope="col">총 후원 수익</th>
                    <th scope="col">
                      지급 상태 <HelpTip align="end" label="지급 상태" text="후원받은 포인트가 적립 포인트에 들어왔는지 보여 줍니다." />
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {months?.map((row) => (
                    <tr key={row.month} className={points.historyRow}>
                      <td>{row.month}월</td>
                      <td><PrivateValue shown={shown}>{row.count.toLocaleString('ko-KR')}회</PrivateValue></td>
                      <td><PrivateValue shown={shown}>{formatPoints(row.points)}</PrivateValue></td>
                      <td className={styles.revenue}>
                        <PrivateValue shown={shown}>{formatPoints(row.points)}</PrivateValue>
                      </td>
                      <td>{PAID}</td>
                    </tr>
                  ))}
                  {!months?.length && (
                    <tr>
                      <td className={points.emptyCell} colSpan={5}>
                        {monthly.isPending ? <span role="status">후원 수익을 불러오는 중입니다.</span>
                          : monthly.isError ? <span role="alert">후원 수익을 불러오지 못했습니다.</span>
                            : '후원 수익이 없습니다.'}
                      </td>
                    </tr>
                  )}
                </tbody>
              </table>
            </div>
          </div>
        ) : (
          <DonationDetails
            memberId={id}
            currentYear={current.year}
            period={period}
            onPeriodChange={setPeriod}
            shown={shown}
          />
        )}
      </div>
    </div>
  )
}

type DetailsProps = {
  memberId: number
  currentYear: number
  period: HistoryMonth
  onPeriodChange: (period: HistoryMonth) => void
  shown: boolean
}

// 상세내역: 적립 포인트와 한 달 동안 받은 후원 한 건씩
function DonationDetails({ memberId, currentYear, period, onPeriodChange, shown }: DetailsProps) {
  const queryClient = useQueryClient()
  const earnings = useQuery({
    queryKey: ['studio-earnings', memberId],
    queryFn: ({ signal }) => fetchStudioEarnings(signal),
    retry: false,
  })
  const history = useInfiniteQuery({
    queryKey: donationsKey(memberId, period),
    queryFn: ({ pageParam, signal }) => fetchReceivedDonations(period, pageParam, signal),
    initialPageParam: undefined as number | undefined,
    getNextPageParam: (page) => page.hasMore ? page.items.at(-1)?.id : undefined,
    retry: false,
  })
  const rows = history.data?.pages.flatMap((page) => page.items) ?? []

  function selectMonth(next: HistoryMonth) {
    queryClient.removeQueries({ queryKey: donationsKey(memberId, next), exact: true, type: 'inactive' })
    onPeriodChange(next)
  }

  return (
    <div className={styles.panel} role="tabpanel" aria-label="상세내역">
      <section className={points.card} aria-label="적립 포인트">
        <p className={points.balanceLabel}>
          적립 포인트
          <strong className={points.balance}>
            <PrivateValue shown={shown}>
              {earnings.data === undefined ? '-' : formatPoints(earnings.data.earnedPoints)}
            </PrivateValue>
          </strong>
        </p>
        {earnings.isError && <p role="alert">적립 포인트를 불러오지 못했습니다.</p>}
      </section>
      <div className={points.history}>
        <HistoryMonthPicker currentYear={currentYear} period={period} onChange={selectMonth} />
        <div className={points.tableWrap}>
          <table className={points.table} aria-label="받은 후원 내역">
            <thead>
              <tr>
                {DETAIL_COLUMNS.map((column) => <th key={column} scope="col">{column}</th>)}
              </tr>
            </thead>
            <tbody>
              {rows.map((item) => (
                <tr key={item.id} className={points.historyRow}>
                  <td><time dateTime={item.donatedAt}>{HISTORY_DATE.format(new Date(item.donatedAt))}</time></td>
                  <td className={points.historyText}>{item.donorNickname}</td>
                  <td className={points.historyAmount}>
                    <PrivateValue shown={shown}>{formatPoints(item.amount)}</PrivateValue>
                  </td>
                  <td className={points.historyText}>{item.message ?? '-'}</td>
                </tr>
              ))}
              {rows.length === 0 && (
                <tr>
                  <td className={points.emptyCell} colSpan={DETAIL_COLUMNS.length}>
                    {history.isPending ? <span role="status">내역을 불러오는 중입니다.</span>
                      : history.isError ? <span role="alert">내역을 불러오지 못했습니다.</span>
                        : '받은 후원 내역이 없습니다.'}
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
        {history.isFetchNextPageError && <p className={points.historyError} role="alert">다음 내역을 불러오지 못했습니다.</p>}
        {history.hasNextPage && (
          <button
            className={points.moreButton}
            type="button"
            disabled={history.isFetching}
            onClick={() => history.fetchNextPage({ cancelRefetch: false })}
          >
            더 보기
          </button>
        )}
      </div>
    </div>
  )
}

export default StudioDonationsPage
