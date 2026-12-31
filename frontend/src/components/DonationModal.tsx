import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useId, useState, type FormEvent, type ReactElement } from 'react'
import { ApiError, errorMessage } from '../api/client.ts'
import { donate } from '../api/donations.ts'
import { fetchPointBalance } from '../api/points.ts'
import { DONATION_MIN, INSUFFICIENT, donationError, messageError, normalizeMessage } from '../pages/donationRules.ts'
import { parseAmount } from '../pages/pointCharge.ts'
import form from '../styles/form.module.css'
import { CloseIcon, CoinIcon } from './icons.tsx'
import PointChargeModal from './PointChargeModal.tsx'
import styles from './PointChargeModal.module.css'
import { usePointRequestKey } from './usePointRequestKey.ts'

const QUICK_ADDS = [
  { label: '+100', amount: 100 },
  { label: '+500', amount: 500 },
  { label: '+1천', amount: 1_000 },
  { label: '+5천', amount: 5_000 },
  { label: '+1만', amount: 10_000 },
]

type Props = {
  channelId: number
  onClose: () => void
}

function isInsufficient(e: unknown): boolean {
  return e instanceof ApiError && typeof e.body === 'object' && e.body !== null && 'code' in e.body
    && (e.body as { code: unknown }).code === 'POINT_INSUFFICIENT'
}

// 후원 팝업(#73). 충전 팝업과 같은 틀(같은 스타일)이다.
// 보유 포인트는 열 때 다시 읽는다. 읽기 전·실패면 "-"를 보이고 후원하기를 막는다.
// 보유가 모자라면(화면 규칙이든 서버 POINT_INSUFFICIENT든) "충전하기"로 충전 팝업을 연다.
// 성공하면 보유 포인트 캐시를 응답 값으로 고치고 닫는다. 그 밖의 실패는 서버 문구를 보이고 팝업은 그대로 둔다.
// 누를 때 Idempotency-Key를 만들어 싣는다(#74, usePointRequestKey)
function DonationModal({ channelId, onClose }: Props): ReactElement {
  const titleId = useId()
  const amountId = useId()
  const messageId = useId()
  const queryClient = useQueryClient()
  const [amount, setAmount] = useState(DONATION_MIN)
  const [message, setMessage] = useState('')
  const [charging, setCharging] = useState(false)
  const points = useQuery({ queryKey: ['points'], queryFn: fetchPointBalance, refetchOnMount: 'always' })
  const requestKey = usePointRequestKey()
  const mutation = useMutation({
    mutationFn: ({ value, text, key }: { value: number; text: string; key: string }) =>
      donate(channelId, value, text, key),
    onSuccess: (result) => {
      requestKey.settle()
      queryClient.setQueryData(['points'], { balance: result.balance })
      onClose()
    },
    onError: (error) => requestKey.settle(error),
  })
  const balance = points.data?.balance
  const amountError = balance === undefined ? null : donationError(amount, balance)
  const textError = messageError(message)
  const insufficient = amountError === INSUFFICIENT || isInsufficient(mutation.error)
  const blocked = balance === undefined || amountError !== null || textError !== null || mutation.isPending

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    if (blocked) return
    mutation.mutate({ value: amount, text: normalizeMessage(message), key: requestKey.take() })
  }

  // 금액·메시지를 바꾸면 지난 실패 문구를 지우고 키를 버린다(다른 요청이다).
  // 전송 중에 바꾸면 버튼 잠금까지 풀려 두 번 후원되므로, 입력칸은 전송이 끝날 때까지 막는다
  function changeAmount(next: number) {
    setAmount(next)
    requestKey.reset()
    mutation.reset()
  }

  function changeMessage(next: string) {
    setMessage(next)
    requestKey.reset()
    mutation.reset()
  }

  if (charging) {
    return (
      <PointChargeModal
        balance={balance ?? 0}
        onClose={() => setCharging(false)}
        onCharged={(next) => {
          queryClient.setQueryData(['points'], { balance: next })
          setCharging(false)
        }}
      />
    )
  }

  return (
    <div className={styles.backdrop}>
      <div className={styles.dialog} role="dialog" aria-modal="true" aria-labelledby={titleId}>
        <div className={styles.head}>
          <h2 id={titleId} className={styles.title}>
            후원하기
          </h2>
          <button className={styles.close} type="button" aria-label="닫기" onClick={onClose}>
            <CloseIcon className={styles.closeIcon} />
          </button>
        </div>

        <form className={styles.body} onSubmit={handleSubmit}>
          <div className={`${styles.box} ${styles.totalRow}`}>
            <span className={styles.totalLabel}>보유 포인트</span>
            <strong className={styles.total}>{balance === undefined ? '-' : `${balance.toLocaleString('ko-KR')}P`}</strong>
          </div>

          <div className={styles.box}>
            <div className={styles.amountRow}>
              <label className={styles.amountLabel} htmlFor={amountId}>
                후원할 포인트
              </label>
              <div className={styles.amountField}>
                <CoinIcon className={styles.coinIcon} />
                <input
                  id={amountId}
                  className={styles.amountInput}
                  inputMode="numeric"
                  placeholder="0"
                  disabled={mutation.isPending}
                  value={amount === 0 ? '' : amount.toLocaleString('ko-KR')}
                  onChange={(e) => changeAmount(parseAmount(e.target.value))}
                />
                {amount > 0 && (
                  <button
                    className={styles.clear}
                    type="button"
                    disabled={mutation.isPending}
                    aria-label="후원할 포인트 지우기"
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
                  disabled={mutation.isPending}
                  onClick={() => changeAmount(amount + add)}
                >
                  {label}
                </button>
              ))}
            </div>
            {amountError && amount > 0 && (
              <p className={styles.error} role="alert">
                {amountError}
              </p>
            )}
          </div>

          <label className={form.field} htmlFor={messageId}>
            메시지
            <input
              id={messageId}
              className={form.input}
              disabled={mutation.isPending}
              value={message}
              placeholder="메시지를 입력해주세요 (선택)"
              onChange={(e) => changeMessage(e.target.value)}
            />
          </label>
          {textError && (
            <p className={styles.error} role="alert">
              {textError}
            </p>
          )}

          {mutation.isError && (
            <p className={styles.error} role="alert">
              {errorMessage(mutation.error)}
            </p>
          )}
          {insufficient && (
            <button className={styles.noticeLink} type="button" onClick={() => setCharging(true)}>
              충전하기
            </button>
          )}
          <button className={styles.submit} type="submit" disabled={blocked}>
            후원하기
          </button>
        </form>
      </div>
    </div>
  )
}

export default DonationModal
