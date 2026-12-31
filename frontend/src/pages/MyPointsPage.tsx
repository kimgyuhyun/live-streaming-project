import { useInfiniteQuery, useQuery, useQueryClient, type InfiniteData } from '@tanstack/react-query'
import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { ApiError, errorMessage } from '../api/client.ts'
import { fetchMe } from '../api/members.ts'
import {
  fetchChargeHistory,
  fetchDonationHistory,
  type ChargeHistoryItem,
  type DonationHistoryItem,
  type HistoryMonth,
  type HistoryPage,
} from '../api/pointHistory.ts'
import { cancelPayment, fetchPointBalance, type PointBalanceResponse } from '../api/points.ts'
import ConfirmModal from '../components/ConfirmModal.tsx'
import { CoinIcon } from '../components/icons.tsx'
import PointChargeModal from '../components/PointChargeModal.tsx'
import { usePointRequestKey } from '../components/usePointRequestKey.ts'
import HistoryMonthPicker from './HistoryMonthPicker.tsx'
import styles from './MyPointsPage.module.css'
import { currentHistoryMonth, HISTORY_DATE } from './historyDates.ts'
import { confirmPointPayment, PAYMENT_FAILED, PAYMENT_PENDING, paymentResultMessage } from './confirmPointPayment.ts'

type Tab = 'use' | 'charge'

const TABS: { value: Tab; label: string; columns: string[]; empty: string }[] = [
  {
    value: 'use',
    label: '사용 내역',
    columns: ['사용일시', '사용 포인트', '사용내용', '사용채널', '후원 메시지'],
    empty: '사용 내역이 없습니다.',
  },
  {
    value: 'charge',
    label: '충전 내역',
    columns: ['충전일시', '구분', '충전 포인트', '충전 후 보유 포인트', '상태'],
    empty: '충전 내역이 없습니다.',
  },
]

const CHARGE_METHOD_LABEL: Record<ChargeHistoryItem['method'], string> = {
  KAKAOPAY: '카카오페이',
  TOSSPAYMENTS: '토스페이먼츠',
  NICEPAYMENTS: '나이스페이먼츠',
  FREE: '무료',
}

const CHARGE_STATUS_LABEL: Record<ChargeHistoryItem['status'], string> = {
  CREDITED: '충전 완료',
  CANCELLING: '취소 중',
  CANCELLED: '취소됨',
  REJECTING: '취소 중',
  REJECTED: '취소됨',
}

// 확정 사양 8절의 포인트 규칙을 그대로 옮긴다
const USE_NOTES = [
  '충전한 포인트로 라이브 방송 중인 스트리머에게 후원할 수 있습니다.',
  '한 번에 100포인트 이상, 100포인트 단위로 보유 포인트 안에서 후원할 수 있습니다.',
  '후원에는 메시지를 100자까지 붙일 수 있습니다.',
  '내 채널에는 후원할 수 없습니다.',
  '후원한 포인트는 같은 양이 스트리머의 적립 포인트로 들어갑니다. 수수료는 없습니다.',
  '포인트 충전·사용 내역은 이 페이지에서 최근순으로 확인할 수 있습니다.',
]

const CHARGE_NOTES = [
  '충전한 포인트는 바로 보유 포인트에 들어갑니다.',
  '한 번에 1,000~100,000포인트를 1,000포인트 단위로 충전할 수 있습니다.',
  '보유 포인트는 1,000,000포인트를 넘을 수 없으며, 넘게 되는 충전은 거부됩니다.',
  '후원에 사용한 포인트는 되돌릴 수 없습니다.',
  '스트리머의 적립 포인트를 꺼내 쓰는(출금) 기능은 없습니다.',
]

const POINTS_KEY = ['points']
type ChargeDialog = { balanceRevision: number }
const HISTORY_KEY = 'point-history'
const CANCELLATION_POLL_MS = 5_000

function isCancellationPending(item: ChargeHistoryItem | DonationHistoryItem) {
  return 'chargedAt' in item && (item.status === 'CANCELLING' || item.status === 'REJECTING')
}

function historyKey(memberId: number | undefined, tab: Tab, { year, month }: HistoryMonth) {
  return [HISTORY_KEY, memberId, tab, year, month]
}

// 헤더의 포인트(지갑) 버튼 → 내 포인트. 충전 성공 응답의 새 잔액을 반영한 뒤 충전 내역을 갱신한다.
function MyPointsPage() {
  const me = useQuery({ queryKey: ['me'], queryFn: fetchMe, retry: false })
  // 다시 조회하다 실패하면 받아 둔 회원으로 계속 보인다. 화면을 없애면 열어 둔 충전 팝업과 결제 확인이 사라진다
  const loggedIn = me.data !== undefined
  const points = useQuery({ queryKey: POINTS_KEY, queryFn: fetchPointBalance, enabled: loggedIn })
  const queryClient = useQueryClient()
  const [searchParams, setSearchParams] = useSearchParams()
  const [returnedPayment, setReturnedPayment] = useState<{ paymentId: string; hadSdkError: boolean }>()
  const [paymentNotice, setPaymentNotice] = useState<string>()
  const balanceRevision = useRef(0)
  const [tab, setTab] = useState<Tab>('use')
  const [chargeDialog, setChargeDialog] = useState<ChargeDialog>()
  const [cancelDialog, setCancelDialog] = useState<ChargeHistoryItem>()
  const [cancellationPending, setCancellationPending] = useState(false)
  const cancelInFlight = useRef(false)
  const cancellationKey = usePointRequestKey()
  const cancellationPaymentId = useRef<string | null>(null)
  const [{ year: initialYear, month: initialMonth }] = useState(currentHistoryMonth)
  const [period, setPeriod] = useState({ year: initialYear, month: initialMonth })
  const memberId = me.data?.id
  const history = useInfiniteQuery({
    queryKey: historyKey(memberId, tab, period),
    queryFn: ({ pageParam, signal }): Promise<HistoryPage<ChargeHistoryItem | DonationHistoryItem>> =>
      tab === 'charge'
        ? fetchChargeHistory(period, typeof pageParam === 'string' ? pageParam : undefined, signal)
        : fetchDonationHistory(period, typeof pageParam === 'number' ? pageParam : undefined, signal),
    enabled: loggedIn,
    initialPageParam: undefined as string | number | undefined,
    getNextPageParam: (page) => page.hasMore ? page.items.at(-1)?.id : undefined,
    refetchInterval: (query) => query.state.data?.pages.some((page) => page.items.some(isCancellationPending))
      ? CANCELLATION_POLL_MS
      : false,
    retry: false,
  })

  const previouslyPending = useRef(false)
  useEffect(() => {
    if (tab !== 'charge' || !history.data) return
    const pending = history.data.pages.some((page) => page.items.some(isCancellationPending))
    if (pending || previouslyPending.current) {
      void queryClient.invalidateQueries({ queryKey: POINTS_KEY })
    }
    previouslyPending.current = pending
  }, [tab, history.data, history.dataUpdatedAt, queryClient])

  const applyChargeBalance = useCallback(async (balance: number, startedAtRevision: number, signal?: AbortSignal) => {
    if (signal?.aborted) return
    const current = balanceRevision.current
    balanceRevision.current += 1
    if (startedAtRevision !== current) {
      void queryClient.invalidateQueries({ queryKey: POINTS_KEY })
      return
    }
    await queryClient.cancelQueries({ queryKey: POINTS_KEY })
    if (!signal?.aborted && balanceRevision.current === current + 1) {
      queryClient.setQueryData<PointBalanceResponse>(POINTS_KEY, { balance })
    }
  }, [queryClient])

  useEffect(() => {
    const paymentId = searchParams.get('paymentId')
    if (!paymentId) return
    setReturnedPayment({ paymentId, hadSdkError: searchParams.has('code') })
    const next = new URLSearchParams(searchParams)
    for (const key of ['paymentId', 'code', 'message', 'txId', 'transactionType', 'pgCode', 'pgMessage']) next.delete(key)
    setSearchParams(next, { replace: true })
  }, [searchParams, setSearchParams])

  useEffect(() => {
    if (!returnedPayment || memberId === undefined) return
    const controller = new AbortController()
    const { paymentId, hadSdkError } = returnedPayment
    const startedAtRevision = balanceRevision.current
    setPaymentNotice(undefined)
    void confirmPointPayment(paymentId, hadSdkError, () => setPaymentNotice(PAYMENT_PENDING), controller.signal)
      .then(async (result) => {
        if (result.status === 'CREDITED') {
          await applyChargeBalance(result.balance, startedAtRevision, controller.signal)
        }
        if (controller.signal.aborted) return
        if (result.status === 'CREDITED' || result.status === 'REJECTING' || result.status === 'REJECTED') {
          void queryClient.invalidateQueries({ queryKey: [HISTORY_KEY, memberId, 'charge'] })
        }
        setPaymentNotice(paymentResultMessage(result, hadSdkError))
      })
      .catch((error: unknown) => {
        if (controller.signal.aborted) return
        if (hadSdkError) setPaymentNotice(PAYMENT_FAILED)
        // 내 결제가 아니면(404) 들어올 포인트가 없다. 그 밖의 실패는 결제 결과를 모르는 것이라 다시 결제하게 하지 않는다
        else if (error instanceof ApiError && error.status === 404) setPaymentNotice(errorMessage(error))
        else setPaymentNotice(PAYMENT_PENDING)
      })
    return () => controller.abort()
  }, [returnedPayment, memberId, queryClient, applyChargeBalance])

  if (me.isPending) return null
  if (!loggedIn) {
    return (
      <p>
        <Link to="/login">로그인</Link>이 필요합니다
      </p>
    )
  }

  // 읽기 전·읽지 못했으면 undefined. 0으로 보이면 팝업의 상한 미리 검사가 틀린 잔액으로 돈다
  const balance = points.data?.balance

  function closeChargeDialog(dialog: ChargeDialog) {
    setChargeDialog((current) => current === dialog ? undefined : current)
  }

  function handleCharged(next: number, dialog: ChargeDialog) {
    void applyChargeBalance(next, dialog.balanceRevision)
    void queryClient.invalidateQueries({ queryKey: [HISTORY_KEY, memberId, 'charge'] })
    closeChargeDialog(dialog)
  }

  async function handleCancel(item: ChargeHistoryItem) {
    if (item.paymentId === null || cancelInFlight.current) return
    cancelInFlight.current = true
    setCancellationPending(true)
    setCancelDialog(undefined)
    setPaymentNotice(undefined)
    if (cancellationPaymentId.current !== item.paymentId) {
      cancellationKey.reset()
      cancellationPaymentId.current = item.paymentId
    }
    const revision = balanceRevision.current
    const chargeHistory = { queryKey: [HISTORY_KEY, memberId, 'charge'] }
    try {
      const result = await cancelPayment(item.paymentId, cancellationKey.take())
      cancellationKey.settle()
      await applyChargeBalance(result.balance, revision)
      const { status } = result
      if (status === 'CANCELLING' || status === 'CANCELLED') {
        await queryClient.cancelQueries(chargeHistory)
        queryClient.setQueriesData<InfiniteData<HistoryPage<ChargeHistoryItem>>>(chargeHistory, (data) => data && ({
          ...data,
          pages: data.pages.map((page) => ({
            ...page,
            items: page.items.map((charge) => charge.paymentId === result.paymentId && charge.status !== 'CANCELLED'
              ? { ...charge, status, cancellable: false, cancelFailed: false }
              : charge),
          })),
        }))
      }
    } catch (error) {
      cancellationKey.settle(error)
      setPaymentNotice(errorMessage(error))
      void queryClient.invalidateQueries({ queryKey: POINTS_KEY })
    } finally {
      void queryClient.invalidateQueries(chargeHistory)
      cancelInFlight.current = false
      setCancellationPending(false)
    }
  }

  function selectHistory(nextTab: Tab, nextPeriod: HistoryMonth) {
    queryClient.removeQueries({ queryKey: historyKey(memberId, nextTab, nextPeriod), exact: true, type: 'inactive' })
    setTab(nextTab)
    setPeriod(nextPeriod)
  }

  const current = TABS.find((t) => t.value === tab) ?? TABS[0]
  const rows = history.data?.pages.flatMap((page) => page.items) ?? []
  const notice = paymentNotice ?? (rows.some((item) => 'chargedAt' in item && item.status === 'CANCELLING')
    ? '충전을 취소하고 있습니다. 끝나면 내역에 표시됩니다'
    : undefined)

  return (
    <div className={styles.page}>
      <h1 className={styles.title}>내 포인트</h1>
      <div className={styles.panel}>
        {notice && <p role="status">{notice}</p>}
        <section className={styles.card} aria-label="보유 포인트">
          <div className={styles.balanceRow}>
            <span className={styles.coin} aria-hidden="true">
              <CoinIcon className={styles.coinIcon} />
            </span>
            <p className={styles.balanceLabel}>
              보유 중인 포인트 <strong className={styles.balance}>
                {balance === undefined ? '-' : `${balance.toLocaleString('ko-KR')}P`}
              </strong>
            </p>
            <button
              className={styles.primaryButton}
              type="button"
              disabled={balance === undefined}
              onClick={() => setChargeDialog({ balanceRevision: balanceRevision.current })}
            >
              충전하기
            </button>
          </div>
        </section>
        {chargeDialog && balance !== undefined && (
          <PointChargeModal
            balance={balance}
            onClose={() => closeChargeDialog(chargeDialog)}
            onCharged={(next) => handleCharged(next, chargeDialog)}
          />
        )}
        {cancelDialog && (
          <ConfirmModal
            title="충전 취소"
            confirmLabel="확인"
            onConfirm={() => void handleCancel(cancelDialog)}
            onClose={() => setCancelDialog(undefined)}
          >
            {cancelDialog.amount.toLocaleString('ko-KR')}포인트 충전을 취소할까요?
          </ConfirmModal>
        )}

        <div className={styles.tabs} role="tablist" aria-label="포인트 내역">
          {TABS.map(({ value, label }) => (
            <button
              key={value}
              className={`${styles.tab} ${tab === value ? styles.tabActive : ''}`}
              type="button"
              role="tab"
              aria-selected={tab === value}
              onClick={() => selectHistory(value, period)}
            >
              {label}
            </button>
          ))}
        </div>

        <div className={styles.history} role="tabpanel" aria-label={current.label}>
          <HistoryMonthPicker currentYear={initialYear} period={period} onChange={(next) => selectHistory(tab, next)} />
          <div className={styles.tableWrap}>
            <table className={styles.table} aria-label={current.label}>
              <thead>
                <tr>
                  {current.columns.map((column) => (
                    <th key={column} scope="col">
                      {column}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {rows.map((item) => (
                  <HistoryRow key={item.id} item={item} onCancel={setCancelDialog} cancellationPending={cancellationPending} />
                ))}
                {rows.length === 0 && (
                  <tr>
                    <td className={styles.emptyCell} colSpan={current.columns.length}>
                      {history.isPending ? <span role="status">내역을 불러오는 중입니다.</span>
                        : history.isError ? <span role="alert">내역을 불러오지 못했습니다.</span>
                          : current.empty}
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

        <div className={styles.guides}>
          <Guide title="포인트 이용안내" notes={USE_NOTES} />
          <Guide title="포인트 충전안내" notes={CHARGE_NOTES} />
        </div>
      </div>
    </div>
  )
}

function HistoryRow({ item, onCancel, cancellationPending }: {
  item: ChargeHistoryItem | DonationHistoryItem
  onCancel: (item: ChargeHistoryItem) => void
  cancellationPending: boolean
}) {
  if ('chargedAt' in item) {
    return (
      <tr className={styles.historyRow}>
        <td><time dateTime={item.chargedAt}>{HISTORY_DATE.format(new Date(item.chargedAt))}</time></td>
        <td>{CHARGE_METHOD_LABEL[item.method]}</td>
        <td className={styles.historyAmount}>{item.amount.toLocaleString('ko-KR')}P</td>
        <td className={styles.historyAmount}>{item.balanceAfter === null ? '-' : `${item.balanceAfter.toLocaleString('ko-KR')}P`}</td>
        <td>
          {CHARGE_STATUS_LABEL[item.status]}
          {item.cancelFailed && <p>취소하지 못했습니다</p>}
          {item.cancellable && item.paymentId !== null && item.method !== 'FREE' && (
            <button
              className={styles.moreButton}
              type="button"
              disabled={cancellationPending}
              onClick={() => onCancel(item)}
            >취소</button>
          )}
        </td>
      </tr>
    )
  }
  return (
    <tr className={styles.historyRow}>
      <td><time dateTime={item.donatedAt}>{HISTORY_DATE.format(new Date(item.donatedAt))}</time></td>
      <td className={styles.historyAmount}>{item.amount.toLocaleString('ko-KR')}P</td>
      <td>후원</td>
      <td className={styles.historyText}>{item.channelName}</td>
      <td className={styles.historyText}>{item.message ?? '-'}</td>
    </tr>
  )
}

function Guide({ title, notes }: { title: string; notes: string[] }) {
  return (
    <section className={styles.guide} aria-label={title}>
      <h2 className={styles.guideTitle}>{title}</h2>
      <ul className={styles.notes}>
        {notes.map((note) => (
          <li key={note}>{note}</li>
        ))}
      </ul>
    </section>
  )
}

export default MyPointsPage
