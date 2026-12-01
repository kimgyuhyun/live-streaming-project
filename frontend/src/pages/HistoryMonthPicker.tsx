import type { HistoryMonth } from '../api/pointHistory.ts'
import { ChevronDownIcon } from '../components/icons.tsx'
import styles from './MyPointsPage.module.css'

type Props = {
  currentYear: number
  period: HistoryMonth
  onChange: (period: HistoryMonth) => void
}

function HistoryMonthPicker({ currentYear, period, onChange }: Props) {
  return (
    <div className={styles.filters}>
      <label className={styles.selectWrap}>
        <span className={styles.srOnly}>연도</span>
        <select
          className={styles.select}
          value={period.year}
          onChange={(event) => onChange({ ...period, year: Number(event.target.value) })}
        >
          {[currentYear - 1, currentYear].map((year) => (
            <option key={year} value={year}>
              {year}년
            </option>
          ))}
        </select>
        <ChevronDownIcon className={styles.selectIcon} />
      </label>
      <label className={styles.selectWrap}>
        <span className={styles.srOnly}>월</span>
        <select
          className={styles.select}
          value={period.month}
          onChange={(event) => onChange({ ...period, month: Number(event.target.value) })}
        >
          {Array.from({ length: 12 }, (_, i) => i + 1).map((month) => (
            <option key={month} value={month}>
              {month}월
            </option>
          ))}
        </select>
        <ChevronDownIcon className={styles.selectIcon} />
      </label>
    </div>
  )
}

export default HistoryMonthPicker
