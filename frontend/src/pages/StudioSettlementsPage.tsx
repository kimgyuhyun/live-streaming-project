import { useState } from 'react'
import { Link, useOutletContext } from 'react-router'
import type { MemberResponse } from '../api/members.ts'
import HelpTip from '../components/HelpTip.tsx'
import { CoinIcon, DownloadIcon, PrintIcon } from '../components/icons.tsx'
import { downloadCsv } from './downloadCsv.ts'
import { currentHistoryMonth } from './historyDates.ts'
import points from './MyPointsPage.module.css'
import analytics from './StudioAnalytics.module.css'
import { PrivateValue, RevenueHeader, YearQuery } from './StudioRevenue.tsx'
import styles from './StudioRevenue.module.css'

const TOTAL_HELP = '각 항목의 수익에서 세금을 뺀 뒤 지급받는 금액입니다.'

// 스튜디오 > 수익 관리 > 정산 내역. 아직 정산 기능이 없어 금액은 늘 0원이고 표는 늘 비어 있다
function StudioSettlementsPage() {
  const { role } = useOutletContext<MemberResponse>()
  const [currentYear] = useState(() => currentHistoryMonth().year)
  const [year, setYear] = useState(currentYear)
  const [shown, setShown] = useState(false)

  if (role !== 'STREAMER') return <p>스트리머만 쓸 수 있습니다</p>

  return (
    <div className={analytics.page}>
      <RevenueHeader title="정산 내역" shown={shown} onShownChange={setShown}>
        <div className={`${analytics.controls} ${styles.noPrint}`}>
          <YearQuery currentYear={currentYear} onQuery={setYear} />
          <button
            className={analytics.secondaryButton}
            type="button"
            onClick={() => downloadCsv(`settlements_${year}.csv`, '\uFEFF구분,포인트 후원(원),총 정산액(원)')}
          >
            <DownloadIcon className={analytics.buttonIcon} />
            다운로드
          </button>
          <button className={analytics.secondaryButton} type="button" onClick={() => window.print()}>
            <PrintIcon className={analytics.buttonIcon} />
            인쇄
          </button>
        </div>
      </RevenueHeader>
      <div className={analytics.card}>
        <div className={styles.intro}>
          <p className={styles.total}>
            <CoinIcon className={styles.totalIcon} />
            {year}년 총 정산액 /
            <strong className={styles.totalValue}><PrivateValue shown={shown}>0원</PrivateValue></strong>
          </p>
          <ul className={points.notes}>
            <li>총 정산액은 {TOTAL_HELP}</li>
            <li>
              후원으로 받은 포인트는 <Link className={styles.link} to="/studio/revenue/donations">후원 수익</Link>에서 확인해 주세요.
            </li>
          </ul>
        </div>
        <div className={points.tableWrap}>
          <table className={`${points.table} ${styles.settlements}`} aria-label={`${year}년 정산 내역`}>
            <thead>
              <tr>
                <th scope="col" rowSpan={2}>구분</th>
                <th scope="colgroup">항목별 수익 내역</th>
                <th className={styles.totalHead} scope="col" rowSpan={2}>
                  총 정산액 <HelpTip align="end" label="총 정산액" text={TOTAL_HELP} />
                </th>
              </tr>
              <tr>
                <th scope="col">포인트 후원</th>
              </tr>
            </thead>
            <tbody>
              <tr>
                <td className={points.emptyCell} colSpan={3}>
                  <PrivateValue shown={shown}>정산 내역이 없습니다.</PrivateValue>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </div>
  )
}

export default StudioSettlementsPage
