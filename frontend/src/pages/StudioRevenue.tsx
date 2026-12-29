import { type ReactNode, useState } from 'react'
import { ChevronDownIcon } from '../components/icons.tsx'
import points from './MyPointsPage.module.css'
import analytics from './StudioAnalytics.module.css'
import styles from './StudioRevenue.module.css'
import parts from './StudioSettingsPage.module.css'

type HeaderProps = {
  title: string
  shown: boolean
  onShownChange: (shown: boolean) => void
  children?: ReactNode
}

// 제목 줄: 제목 | 정보 보기. children은 오른쪽 끝에 놓인다
export function RevenueHeader({ title, shown, onShownChange, children }: HeaderProps) {
  return (
    <div className={analytics.header}>
      <div className={styles.titleRow}>
        <h1 className={analytics.title}>{title}</h1>
        <label className={styles.shownSwitch}>
          정보 보기
          <input
            className={parts.switch}
            type="checkbox"
            role="switch"
            checked={shown}
            onChange={(event) => onShownChange(event.target.checked)}
          />
        </label>
      </div>
      {children}
    </div>
  )
}

// 정보 보기를 꺼 두면 값 대신 흐린 점을 보인다. 방송 화면에 수익이 비치지 않게 기본으로 숨긴다
export function PrivateValue({ shown, children }: { shown: boolean; children: ReactNode }) {
  if (shown) return children
  return (
    <span className={styles.hidden}>
      <span className={styles.hiddenValue} aria-hidden="true">•••</span>
      <span className={points.srOnly}>숨김</span>
    </span>
  )
}

// 연도를 고르고 조회를 눌러야 바뀐다
export function YearQuery({ currentYear, onQuery }: { currentYear: number; onQuery: (year: number) => void }) {
  const [year, setYear] = useState(currentYear)
  return (
    <>
      <label className={points.selectWrap}>
        <span className={points.srOnly}>연도</span>
        <select className={points.select} value={year} onChange={(event) => setYear(Number(event.target.value))}>
          {[currentYear - 1, currentYear].map((option) => <option key={option} value={option}>{option}년</option>)}
        </select>
        <ChevronDownIcon className={points.selectIcon} />
      </label>
      <button className={analytics.primaryButton} type="button" onClick={() => onQuery(year)}>조회</button>
    </>
  )
}
