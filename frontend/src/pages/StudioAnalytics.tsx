import { type ReactNode, useEffect, useRef, useState } from 'react'
import { ChevronDownIcon, DownloadIcon } from '../components/icons.tsx'
import { analyticsStartMin, defaultRange, formatRange, type DateRange } from './analyticsRange.ts'
import styles from './StudioAnalytics.module.css'

type AnalyticsHeaderProps = {
  title: string
  initialRange?: DateRange
  onQuery?: (range: DateRange) => void
  onDownload?: () => void
}

// 제목 줄: 왼쪽 제목, 오른쪽 기간 고르기·조회·다운로드
export function AnalyticsHeader({ title, initialRange, onQuery, onDownload }: AnalyticsHeaderProps) {
  const [initial] = useState(() => initialRange ?? defaultRange(new Date()))
  const [range, setRange] = useState(initial)
  const [open, setOpen] = useState(false)
  const ref = useRef<HTMLDivElement>(null)
  // 날짜 칸은 20일을 치는 도중에 2일도 change로 알린다. 도중 값에 맞춘 시작일이 남지 않게 종료일을 고치기 전 시작일에서 매번 다시 맞춘다.
  const startBeforeEndEdit = useRef(initial.from)
  const today = initial.to
  const startMin = onQuery ? analyticsStartMin(range.to) : undefined
  const invalidRange = !!startMin && (range.from < startMin || range.from > range.to || range.to > today)

  // 날짜 입력은 다섯 자리 연도도 허용하므로 조회 API의 네 자리 연도 형식으로 제한한다.
  function acceptsDate(value: string) {
    return value !== '' && (!onQuery || value.length === today.length)
  }

  function changeEnd(to: string) {
    if (!acceptsDate(to)) return
    let from = range.from
    if (onQuery) {
      from = startBeforeEndEdit.current
      const earliest = analyticsStartMin(to)
      if (from < earliest) from = earliest
      if (from > to) from = to
    }
    setRange({ from, to })
  }

  useEffect(() => {
    if (!open) return
    function closeOnOutside(e: MouseEvent) {
      if (!ref.current?.contains(e.target as Node)) setOpen(false)
    }
    document.addEventListener('mousedown', closeOnOutside)
    return () => document.removeEventListener('mousedown', closeOnOutside)
  }, [open])

  return (
    <div className={styles.header}>
      <h1 className={styles.title}>{title}</h1>
      <div className={styles.controls}>
        <div className={styles.rangeWrap} ref={ref}>
          <button
            className={styles.rangeButton}
            type="button"
            aria-label={`조회 기간 ${formatRange(range)}`}
            aria-expanded={open}
            onClick={() => setOpen((o) => !o)}
          >
            {formatRange(range)}
            <ChevronDownIcon className={styles.chevron} />
          </button>
          {open && (
            <div className={styles.rangePopover}>
              <label className={styles.dateField}>
                시작일
                <input
                  className={styles.dateInput}
                  type="date"
                  value={range.from}
                  min={startMin}
                  max={range.to}
                  onChange={(e) => {
                    if (acceptsDate(e.target.value)) setRange({ ...range, from: e.target.value })
                  }}
                />
              </label>
              <label className={styles.dateField}>
                종료일
                <input
                  className={styles.dateInput}
                  type="date"
                  value={range.to}
                  min={onQuery ? undefined : range.from}
                  max={today}
                  onFocus={() => {
                    startBeforeEndEdit.current = range.from
                  }}
                  onChange={(e) => changeEnd(e.target.value)}
                />
              </label>
            </div>
          )}
        </div>
        <button className={styles.primaryButton} type="button" onClick={() => onQuery?.(range)} disabled={invalidRange}>
          조회
        </button>
        <button
          className={styles.secondaryButton}
          type="button"
          onClick={onDownload}
          disabled={onQuery !== undefined && onDownload === undefined}
        >
          <DownloadIcon className={styles.buttonIcon} />
          다운로드
        </button>
      </div>
    </div>
  )
}

export type Stat = {
  label: string
  // 이름 옆 작은 글자(예: 후원 "총 0건")
  sub?: string
  value: string
  unit?: string
}

// 숫자 칸 표. 넓으면 한 줄에 다섯 칸
export function StatGrid({ stats }: { stats: Stat[] }) {
  return (
    <dl className={styles.stats}>
      {stats.map(({ label, sub, value, unit }) => (
        <div key={label} className={styles.stat}>
          <dt className={styles.statLabel}>
            {label}
            {sub && <span className={styles.statSub}>{sub}</span>}
          </dt>
          <dd className={styles.statValue}>
            {value}
            {unit && <span className={styles.statUnit}>{unit}</span>}
          </dd>
        </div>
      ))}
    </dl>
  )
}

export type AnalyticsTableRow = { id: number; cells: ReactNode[] }

type AnalyticsTableProps = {
  label: string
  columns: string[]
  emptyText: ReactNode
  rows?: AnalyticsTableRow[]
}

// 첫 칸(영상)이 넓은 목록 표. 동영상 분석의 빈 화면도 공유한다.
export function EmptyTable({ label, columns, emptyText, rows = [] }: AnalyticsTableProps) {
  return (
    <div className={styles.tableWrap}>
      <table className={styles.table} aria-label={label}>
        <thead>
          <tr>
            {columns.map((column) => (
              <th key={column} scope="col">
                {column}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.length === 0 && (
            <tr>
              <td className={styles.emptyCell} colSpan={columns.length}>
                {emptyText}
              </td>
            </tr>
          )}
          {rows.map(({ id, cells }) => (
            <tr key={id}>
              {cells.map((cell, index) => <td key={columns[index]}>{cell}</td>)}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}
