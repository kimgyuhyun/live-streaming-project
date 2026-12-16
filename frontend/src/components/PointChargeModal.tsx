import { useMutation, useQuery } from '@tanstack/react-query'
import { useEffect, useId, useRef, useState, type FormEvent } from 'react'
import { chargePoints, fetchChargeOptions, startPayment, type PaymentMethod, type StartPaymentResponse } from '../api/points.ts'
import { errorMessage } from '../api/client.ts'
import { confirmPointPayment, PAYMENT_PENDING, paymentResultMessage } from '../pages/confirmPointPayment.ts'
import { CHARGE_MIN, chargeError, parseAmount } from '../pages/pointCharge.ts'
import { CloseIcon, CoinIcon } from './icons.tsx'
import styles from './PointChargeModal.module.css'
import { usePointRequestKey } from './usePointRequestKey.ts'

const QUICK_ADDS = [
  { label: '+1천', amount: 1_000 },
  { label: '+5천', amount: 5_000 },
  { label: '+1만', amount: 10_000 },
  { label: '+5만', amount: 50_000 },
  { label: '+10만', amount: 100_000 },
]

// 안내보기에 보이는 글. 확정 사양 8절의 포인트 규칙을 옮긴다
const NOTICES = [
  '충전한 포인트로 라이브 방송 중인 스트리머에게 후원할 수 있습니다.',
  '결제를 확인하면 보유 포인트에 들어갑니다.',
  '한 번에 1,000~100,000포인트를 1,000포인트 단위로 충전할 수 있습니다.',
  '보유 포인트는 1,000,000포인트를 넘을 수 없으며, 넘게 되는 충전은 거부됩니다.',
  '후원은 한 번에 100포인트 이상, 100포인트 단위로 보유 포인트 안에서 할 수 있습니다.',
  '후원에 이미 사용한 포인트는 되돌릴 수 없습니다.',
  '같은 충전 요청이 두 번 들어와도(버튼을 두 번 누르거나 응답이 늦어 다시 보낸 경우) 한 번만 충전됩니다.',
  '모든 충전·후원은 포인트 내역에 한 줄씩 남으며, 보유 포인트는 언제나 내역의 합과 같습니다.',
  '포인트 충전 및 사용 내역은 헤더의 포인트 아이콘 > 내 포인트에서 확인할 수 있습니다.',
]

const PAYMENT_METHOD_LABELS: Record<PaymentMethod, string> = {
  KAKAOPAY: '카카오페이',
  TOSSPAYMENTS: '토스페이먼츠',
  NICEPAYMENTS: '나이스페이먼츠',
}

type ChargeMethod = 'FREE' | PaymentMethod
type PaymentNotice = { message: string; awaitingConfirmation: boolean }

async function openPayment(payment: StartPaymentResponse, method: PaymentMethod, signal: AbortSignal): Promise<boolean | null> {
  try {
    const portone = await import('@portone/browser-sdk/v2')
    signal.throwIfAborted()
    const result = await portone.requestPayment({
      storeId: payment.storeId,
      channelKey: payment.channelKey,
      paymentId: payment.paymentId,
      orderName: payment.orderName,
      totalAmount: payment.amount,
      currency: 'KRW',
      payMethod: method === 'KAKAOPAY' ? 'EASY_PAY' : 'CARD',
      windowType: { pc: method === 'KAKAOPAY' ? 'IFRAME' : undefined, mobile: 'REDIRECTION' },
      redirectUrl: new URL('/me/points', window.location.origin).href,
    })
    return result === undefined ? null : result.code !== undefined
  } catch {
    signal.throwIfAborted()
    return true
  }
}

type Props = {
  balance: number
  onClose: () => void
  // 충전이 성공하면 새 보유 포인트로 부른다
  onCharged: (balance: number) => void
}

// 포인트 충전 팝업. 금액 입력·빠른 더하기·충전 후 보유 포인트 미리 보기·안내보기.
// 충전하기는 서버에 충전을 보내고, 성공하면 새 보유 포인트로 onCharged를 부른다. 실패하면 이유를 보이고 팝업은 그대로 둔다
function PointChargeModal({ balance, onClose, onCharged }: Props) {
  const titleId = useId()
  const [amount, setAmount] = useState(CHARGE_MIN)
  const [noticeOpen, setNoticeOpen] = useState(false)
  const [selectedMethod, setSelectedMethod] = useState<ChargeMethod>()
  const [paymentNotice, setPaymentNotice] = useState<PaymentNotice>()
  const paymentCheck = useRef<AbortController>(null)
  useEffect(() => () => paymentCheck.current?.abort(), [])
  const requestKey = usePointRequestKey()
  const options = useQuery({
    queryKey: ['charge-options'],
    queryFn: fetchChargeOptions,
    refetchOnMount: 'always',
  })
  const freeAvailable = options.isSuccess && options.data.freeCharge
  const paymentMethods = options.isSuccess ? options.data.methods : []
  const method = selectedMethod ?? paymentMethods[0] ?? 'FREE'
  const canCharge = !options.isFetching && (method === 'FREE' ? freeAvailable : paymentMethods.includes(method))
  const unavailable = options.isError || (options.isSuccess && !freeAvailable && paymentMethods.length === 0)
  const mutation = useMutation({
    mutationFn: async ({ value, key, method }: { value: number; key: string; method: ChargeMethod }) => {
      if (method === 'FREE') return chargePoints(value, key)

      const controller = new AbortController()
      paymentCheck.current = controller
      try {
        const payment = await startPayment(value, method, key)
        requestKey.settle()
        const hadSdkError = await openPayment(payment, method, controller.signal)
        if (hadSdkError === null) return null
        const showPending = () => setPaymentNotice({ message: PAYMENT_PENDING, awaitingConfirmation: true })
        const confirmed = await confirmPointPayment(payment.paymentId, hadSdkError, showPending, controller.signal)
          .catch((error: unknown) => {
            if (hadSdkError || controller.signal.aborted) throw error
            showPending()
            return null
          })
        if (!confirmed) return null
        setPaymentNotice({
          message: paymentResultMessage(confirmed, hadSdkError),
          awaitingConfirmation: confirmed.status === 'READY' && !hadSdkError,
        })
        return confirmed.status === 'CREDITED' ? confirmed : null
      } finally {
        paymentCheck.current = null
      }
    },
    onSuccess: (result) => {
      requestKey.settle()
      if (result) onCharged(result.balance)
    },
    onError: (error) => {
      setPaymentNotice(undefined)
      requestKey.settle(error)
    },
  })
  const error = chargeError(amount, balance)
  const checkoutLocked = mutation.isPending || paymentNotice?.awaitingConfirmation === true
  const submitDisabled = !canCharge || error !== null || checkoutLocked

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    if (submitDisabled) return
    setPaymentNotice(undefined)
    mutation.mutate({ value: amount, key: requestKey.take(), method })
  }

  // 금액을 바꾸면 지난 실패 문구를 지우고 키를 버린다(다른 요청이다)
  function changeAmount(next: number) {
    setAmount(next)
    setPaymentNotice(undefined)
    requestKey.reset()
    mutation.reset()
  }

  function changeMethod(next: ChargeMethod) {
    if (next === method) return
    setSelectedMethod(next)
    setPaymentNotice(undefined)
    requestKey.reset()
    mutation.reset()
  }

  return (
    <div className={styles.backdrop}>
      <div className={styles.dialog} role="dialog" aria-modal="true" aria-labelledby={titleId}>
        <div className={styles.head}>
          <h2 id={titleId} className={styles.title}>
            포인트 충전하기
          </h2>
          <button className={styles.close} type="button" aria-label="닫기" onClick={onClose}>
            <CloseIcon className={styles.closeIcon} />
          </button>
        </div>

        <form className={styles.body} onSubmit={handleSubmit}>
          <div className={styles.box}>
            <div className={styles.amountRow}>
              <label className={styles.amountLabel} htmlFor="charge-amount">
                충전할 포인트
              </label>
              <div className={styles.amountField}>
                <CoinIcon className={styles.coinIcon} />
                <input
                  id="charge-amount"
                  className={styles.amountInput}
                  inputMode="numeric"
                  placeholder="0"
                  disabled={checkoutLocked}
                  value={amount === 0 ? '' : amount.toLocaleString('ko-KR')}
                  onChange={(e) => changeAmount(parseAmount(e.target.value))}
                />
                {amount > 0 && (
                  <button
                    className={styles.clear}
                    type="button"
                    disabled={checkoutLocked}
                    aria-label="충전할 포인트 지우기"
                    onClick={() => changeAmount(0)}
                  >
                    <CloseIcon className={styles.clearIcon} />
                  </button>
                )}
              </div>
            </div>
            <div className={styles.quickAdds}>
              {QUICK_ADDS.map(({ label, amount: add }) => (
                <button
                  key={label}
                  className={styles.quickAdd}
                  type="button"
                  disabled={checkoutLocked}
                  onClick={() => changeAmount(amount + add)}
                >
                  {label}
                </button>
              ))}
            </div>
            {error && amount > 0 && (
              <p className={styles.error} role="alert">
                {error}
              </p>
            )}
          </div>

          {(paymentMethods.length > 0 || freeAvailable) && (
            <fieldset className={styles.box} disabled={checkoutLocked}>
              <legend className={styles.amountLabel}>충전 방법</legend>
              {paymentMethods.map((paymentMethod) => (
                <label key={paymentMethod}>
                  <input type="radio" name="charge-method" checked={method === paymentMethod} onChange={() => changeMethod(paymentMethod)} />
                  {PAYMENT_METHOD_LABELS[paymentMethod]}
                </label>
              ))}
              {freeAvailable && (
                <label>
                  <input type="radio" name="charge-method" checked={method === 'FREE'} onChange={() => changeMethod('FREE')} />
                  무료 충전
                </label>
              )}
            </fieldset>
          )}

          <div className={`${styles.box} ${styles.totalRow}`}>
            <span className={styles.totalLabel}>충전 후 보유 포인트</span>
            <strong className={styles.total}>{(balance + amount).toLocaleString('ko-KR')}P</strong>
          </div>

          <p className={styles.agree}>
            내용을 확인했으며 포인트 충전에 동의합니다.
            <button className={styles.noticeLink} type="button" onClick={() => setNoticeOpen(true)}>
              안내보기
            </button>
          </p>

          {unavailable && (
            <p className={styles.error} role="status">
              지금은 충전할 수 없습니다
            </p>
          )}
          {mutation.isError && (
            <p className={styles.error} role="alert">
              {errorMessage(mutation.error)}
            </p>
          )}
          {paymentNotice && <p role="status">{paymentNotice.message}</p>}
          <button className={styles.submit} type="submit" disabled={submitDisabled}>
            {canCharge && method === 'FREE' ? '무료 충전하기' : '포인트 충전하기'}
          </button>
        </form>

        {noticeOpen && (
          <section className={styles.notice} aria-label="포인트 충전 안내">
            <div className={styles.noticeHead}>
              <h3 className={styles.noticeTitle}>포인트 충전 안내</h3>
              <button
                className={styles.close}
                type="button"
                aria-label="안내 닫기"
                onClick={() => setNoticeOpen(false)}
              >
                <CloseIcon className={styles.closeIcon} />
              </button>
            </div>
            <ul className={styles.noticeList}>
              {NOTICES.map((notice) => (
                <li key={notice}>{notice}</li>
              ))}
            </ul>
          </section>
        )}
      </div>
    </div>
  )
}

export default PointChargeModal
