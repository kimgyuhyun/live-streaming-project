import { completePayment, type PaymentCompletionResponse } from '../api/points.ts'

export const PAYMENT_PENDING = '결제를 확인하고 있습니다. 확인되면 포인트가 들어옵니다'
export const PAYMENT_FAILED = '결제가 완료되지 않았습니다. 다시 시도해 주세요'
const PAYMENT_REJECTING = '포인트를 넣을 수 없어 결제를 취소하고 있습니다. 결과는 충전 내역에서 볼 수 있습니다'

const RETRY_INTERVAL_MS = 3_000
const MAX_RETRIES = 5

function waitToRetry(signal?: AbortSignal): Promise<void> {
  signal?.throwIfAborted()
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      signal?.removeEventListener('abort', onAbort)
      resolve()
    }, RETRY_INTERVAL_MS)
    function onAbort() {
      clearTimeout(timer)
      reject(signal?.reason)
    }
    signal?.addEventListener('abort', onAbort, { once: true })
  })
}

export async function confirmPointPayment(
  paymentId: string, hadSdkError: boolean, onPending: () => void, signal?: AbortSignal,
): Promise<PaymentCompletionResponse> {
  signal?.throwIfAborted()
  let result = await completePayment(paymentId)
  signal?.throwIfAborted()
  if (hadSdkError || result.status !== 'READY') return result

  onPending()
  for (let retry = 0; retry < MAX_RETRIES && result.status === 'READY'; retry++) {
    await waitToRetry(signal)
    result = await completePayment(paymentId)
    signal?.throwIfAborted()
  }
  return result
}

export function paymentResultMessage(result: PaymentCompletionResponse, hadSdkError: boolean): string {
  if (result.status === 'CREDITED') return `${result.amount.toLocaleString('ko-KR')}포인트가 충전되었습니다`
  if (result.status === 'REJECTING') return PAYMENT_REJECTING
  if (result.status === 'REJECTED') {
    if (result.rejectReason === 'LIMIT') return '보유 포인트가 1,000,000포인트를 넘게 되어 결제를 취소했습니다'
    if (result.rejectReason === 'MISMATCH') return '결제 금액이 달라 결제를 취소했습니다'
  }
  if (result.status === 'READY' && !hadSdkError) return PAYMENT_PENDING
  return PAYMENT_FAILED
}
