import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { chargePoints, fetchChargeOptions } from '../api/points.ts'
import PointChargeModal from './PointChargeModal.tsx'

const { startPayment, completePayment, requestPayment } = vi.hoisted(() => ({
  startPayment: vi.fn(), completePayment: vi.fn(), requestPayment: vi.fn(),
}))
vi.mock('../api/points.ts', () => ({
  chargePoints: vi.fn(), fetchChargeOptions: vi.fn(), fetchPointBalance: vi.fn(), startPayment, completePayment,
}))
vi.mock('@portone/browser-sdk/v2', () => ({ default: { requestPayment }, requestPayment }))

const chargePointsMock = vi.mocked(chargePoints)
const fetchChargeOptionsMock = vi.mocked(fetchChargeOptions)

beforeEach(() => {
  fetchChargeOptionsMock.mockResolvedValue({ methods: [], freeCharge: true })
})

describe('PointChargeModal KakaoPay', () => {
  const paymentId = '5077e64341b842e893afb00441551066'
  const pendingMessage = '결제를 확인하고 있습니다. 확인되면 포인트가 들어옵니다'
  const failureMessage = '결제가 완료되지 않았습니다. 다시 시도해 주세요'
  const rejectingMessage = '포인트를 넣을 수 없어 결제를 취소하고 있습니다. 결과는 충전 내역에서 볼 수 있습니다'
  const ready = { paymentId, status: 'READY', amount: 5_000, balance: 12_000 }

  beforeEach(() => {
    fetchChargeOptionsMock.mockResolvedValue({ methods: ['KAKAOPAY'], freeCharge: false })
    startPayment.mockResolvedValue({ paymentId, amount: 5_000, orderName: '포인트 충전', storeId: 'store-x', channelKey: 'channel-x' })
    completePayment.mockResolvedValue(ready)
    requestPayment.mockResolvedValue({ paymentId })
  })

  afterEach(() => vi.useRealTimers())

  async function payWithKakao() {
    fireEvent.click(await screen.findByLabelText('카카오페이'))
    chooseFiveThousand()
    fireEvent.click(await readyChargeButton())
  }

  it('should open KakaoPay with the started payment and close with the updated balance when confirmation credits the payment', async () => {
    completePayment.mockResolvedValue({ ...ready, status: 'CREDITED', balance: 17_000 })
    const onCharged = vi.fn(() => cleanup())
    renderModal({ balance: 12_000, onCharged })

    await payWithKakao()

    await waitFor(() => expect(onCharged).toHaveBeenCalledWith(17_000))
    expect(startPayment).toHaveBeenCalledWith(5_000, 'KAKAOPAY', expect.stringMatching(/^[\da-f-]{36}$/))
    expect(requestPayment).toHaveBeenCalledWith(expect.objectContaining({
      storeId: 'store-x',
      channelKey: 'channel-x',
      paymentId,
      orderName: '포인트 충전',
      totalAmount: 5_000,
      currency: 'KRW',
      payMethod: 'EASY_PAY',
      windowType: { pc: 'IFRAME', mobile: 'REDIRECTION' },
      redirectUrl: new URL('/me/points', window.location.origin).href,
    }))
    expect(completePayment).toHaveBeenCalledExactlyOnceWith(paymentId)
    expect(screen.queryByRole('dialog')).toBeNull()
  })

  it('should offer free charging alongside KakaoPay when both are enabled', async () => {
    fetchChargeOptionsMock.mockResolvedValue({ methods: ['KAKAOPAY'], freeCharge: true })
    renderModal()

    expect(await screen.findByLabelText('카카오페이')).not.toBeNull()
    expect(screen.getByLabelText('무료 충전')).not.toBeNull()
  })

  it('should show the pending message and keep the dialog open when the first confirmation is READY', async () => {
    const onCharged = vi.fn()
    renderModal({ balance: 12_000, onCharged })

    await payWithKakao()

    expect(await screen.findByText(pendingMessage)).not.toBeNull()
    expect(screen.getByRole('dialog')).not.toBeNull()
    expect(onCharged).not.toHaveBeenCalled()
  })

  it('should keep checkout disabled when a successful payment is still unconfirmed after all five retries', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const onCharged = vi.fn()
    renderModal({ balance: 12_000, onCharged })
    await payWithKakao()
    expect(await screen.findByText(pendingMessage)).not.toBeNull()

    await act(async () => vi.advanceTimersByTimeAsync(15_020))
    expect(completePayment).toHaveBeenCalledTimes(6)
    expect(screen.getByRole('dialog')).not.toBeNull()
    expect(screen.getByText(pendingMessage)).not.toBeNull()
    const submit = chargeButton()
    expect.soft(submit.disabled).toBe(true)
    fireEvent.click(submit)
    await act(async () => vi.advanceTimersByTimeAsync(100))
    expect(startPayment).toHaveBeenCalledTimes(1)
    expect(requestPayment).toHaveBeenCalledTimes(1)
    expect(onCharged).not.toHaveBeenCalled()
  })

  it('should keep the successful checkout locked when the confirmation HTTP response is lost', async () => {
    completePayment.mockRejectedValueOnce(new TypeError('connection lost'))
    const onCharged = vi.fn()
    renderModal({ balance: 12_000, onCharged })
    await payWithKakao()

    await waitFor(() => expect(completePayment).toHaveBeenCalledExactlyOnceWith(paymentId))
    expect(await screen.findByText(pendingMessage)).not.toBeNull()
    const submit = chargeButton()
    expect(submit.disabled).toBe(true)
    fireEvent.click(submit)
    expect(startPayment).toHaveBeenCalledTimes(1)
    expect(requestPayment).toHaveBeenCalledTimes(1)
    expect(onCharged).not.toHaveBeenCalled()
  })

  it('should show the failure message without retrying when the SDK returns an error code and confirmation is READY', async () => {
    requestPayment.mockResolvedValue({ paymentId, code: 'FAIL' })
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const onCharged = vi.fn()
    renderModal({ balance: 12_000, onCharged })

    await payWithKakao()

    expect(await screen.findByText(failureMessage)).not.toBeNull()
    await act(async () => vi.advanceTimersByTimeAsync(15_000))
    expect(completePayment).toHaveBeenCalledExactlyOnceWith(paymentId)
    expect(onCharged).not.toHaveBeenCalled()
    expect(screen.getByRole('dialog')).not.toBeNull()
  })

  it('should explain a cancelled charge rejected because of the balance limit', async () => {
    completePayment.mockResolvedValue({ ...ready, status: 'REJECTED', rejectReason: 'LIMIT' })
    const onCharged = vi.fn()
    renderModal({ balance: 12_000, onCharged })

    await payWithKakao()

    expect(await screen.findByText('보유 포인트가 1,000,000포인트를 넘게 되어 결제를 취소했습니다')).not.toBeNull()
    expect(completePayment).toHaveBeenCalledExactlyOnceWith(paymentId)
    expect(onCharged).not.toHaveBeenCalled()
  })

  it('should explain a cancelled charge rejected because the amount differed', async () => {
    completePayment.mockResolvedValue({ ...ready, status: 'REJECTED', rejectReason: 'MISMATCH' })
    const onCharged = vi.fn()
    renderModal({ balance: 12_000, onCharged })

    await payWithKakao()

    expect(await screen.findByText('결제 금액이 달라 결제를 취소했습니다')).not.toBeNull()
    expect(completePayment).toHaveBeenCalledExactlyOnceWith(paymentId)
    expect(onCharged).not.toHaveBeenCalled()
  })

  it('should show the cancellation-in-progress message without retrying when confirmation returns REJECTING', async () => {
    completePayment.mockResolvedValue({ ...ready, status: 'REJECTING' })
    vi.useFakeTimers({ shouldAdvanceTime: true })
    const onCharged = vi.fn()
    renderModal({ balance: 12_000, onCharged })

    await payWithKakao()

    expect(await screen.findByText(rejectingMessage)).not.toBeNull()
    await act(async () => vi.advanceTimersByTimeAsync(15_000))
    expect(completePayment).toHaveBeenCalledExactlyOnceWith(paymentId)
    expect(onCharged).not.toHaveBeenCalled()
    expect(screen.getByRole('dialog')).not.toBeNull()
  })
})

afterEach(() => {
  cleanup()
  vi.resetAllMocks()
})

function renderModal({
  balance = 0,
  onClose = () => {},
  onCharged = () => {},
}: { balance?: number; onClose?: () => void; onCharged?: (balance: number) => void } = {}) {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <PointChargeModal balance={balance} onClose={onClose} onCharged={onCharged} />
    </QueryClientProvider>,
  )
}

function amountInput() {
  return screen.getByLabelText('충전할 포인트') as HTMLInputElement
}

function chargeButton() {
  return screen.getByRole<HTMLButtonElement>('button', { name: /^(무료|포인트) 충전하기$/ })
}

async function readyChargeButton() {
  return waitFor(() => {
    const button = chargeButton()
    expect(button.disabled).toBe(false)
    return button
  })
}

// 1,000에서 시작하므로 +1천을 네 번 누르면 5,000
function chooseFiveThousand() {
  for (let i = 0; i < 4; i++) fireEvent.click(screen.getByRole('button', { name: '+1천' }))
}

describe('PointChargeModal', () => {
  async function payWithCard(method: 'TOSSPAYMENTS' | 'NICEPAYMENTS', label: string, channelKey: string) {
    const paymentId = '5077e64341b842e893afb00441551066'
    fetchChargeOptionsMock.mockResolvedValue({ methods: ['KAKAOPAY', 'TOSSPAYMENTS', 'NICEPAYMENTS'], freeCharge: false })
    startPayment.mockResolvedValue({ paymentId, amount: 5_000, orderName: '포인트 충전', storeId: 'store-x', channelKey })
    requestPayment.mockResolvedValue({ paymentId })
    completePayment.mockResolvedValue({ paymentId, status: 'CREDITED', amount: 5_000, balance: 17_000 })
    renderModal({ balance: 12_000 })

    fireEvent.click(await screen.findByLabelText(label))
    chooseFiveThousand()
    fireEvent.click(await readyChargeButton())

    await waitFor(() => expect(requestPayment).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
      channelKey,
      paymentId,
      payMethod: 'CARD',
    })))
    expect(startPayment).toHaveBeenCalledExactlyOnceWith(5_000, method, expect.stringMatching(/^[\da-f-]{36}$/))
  }

  it('should open the TossPayments card window with the returned channel key when the member selects TossPayments and submits', async () => {
    await payWithCard('TOSSPAYMENTS', '토스페이먼츠', 'channel-toss')
  })

  it('should open the NicePayments card window with the returned channel key when the member selects NicePayments and submits', async () => {
    await payWithCard('NICEPAYMENTS', '나이스페이먼츠', 'channel-nice')
  })

  it('should show NicePayments and hide TossPayments when charge options exclude TossPayments', async () => {
    fetchChargeOptionsMock.mockResolvedValue({ methods: ['NICEPAYMENTS'], freeCharge: false })
    renderModal()

    expect(await screen.findByLabelText('나이스페이먼츠')).not.toBeNull()
    expect(screen.queryByLabelText('토스페이먼츠')).toBeNull()
  })

  it('should show TossPayments and hide NicePayments when charge options exclude NicePayments', async () => {
    fetchChargeOptionsMock.mockResolvedValue({ methods: ['TOSSPAYMENTS'], freeCharge: false })
    renderModal()

    expect(await screen.findByLabelText('토스페이먼츠')).not.toBeNull()
    expect(screen.queryByLabelText('나이스페이먼츠')).toBeNull()
  })

  it('should offer 무료 충전하기 and charge when free charging is available', async () => {
    chargePointsMock.mockResolvedValue({ amount: 1_000, balance: 3_000 })
    const onCharged = vi.fn()
    renderModal({ balance: 2_000, onCharged })

    await waitFor(() => expect(fetchChargeOptionsMock).toHaveBeenCalledTimes(1))
    const button = await screen.findByRole<HTMLButtonElement>('button', { name: '무료 충전하기' })
    await waitFor(() => expect(button.disabled).toBe(false))
    fireEvent.click(button)

    await waitFor(() => expect(onCharged).toHaveBeenCalledWith(3_000))
  })

  it('should show 지금은 충전할 수 없습니다 and disable submission when no charging method is available', async () => {
    fetchChargeOptionsMock.mockResolvedValue({ methods: [], freeCharge: false })
    renderModal()

    expect(await screen.findByText('지금은 충전할 수 없습니다')).not.toBeNull()
    const submit = chargeButton()
    expect(submit.disabled).toBe(true)
    await act(async () => {
      fireEvent.submit(submit.closest('form')!)
    })
    expect(chargePointsMock).not.toHaveBeenCalled()
  })

  it('should keep the disabled button labeled 포인트 충전하기 and hide 무료 충전하기 while options are pending and when free charging is unavailable', async () => {
    let finishOptions = () => {}
    fetchChargeOptionsMock.mockReturnValue(new Promise((resolve) => {
      finishOptions = () => resolve({ methods: [], freeCharge: false })
    }))
    renderModal()

    expect(screen.getByRole<HTMLButtonElement>('button', { name: '포인트 충전하기' }).disabled).toBe(true)
    expect(screen.queryByRole('button', { name: '무료 충전하기' })).toBeNull()

    finishOptions()
    await screen.findByText('지금은 충전할 수 없습니다')

    expect(screen.getByRole<HTMLButtonElement>('button', { name: '포인트 충전하기' }).disabled).toBe(true)
    expect(screen.queryByRole('button', { name: '무료 충전하기' })).toBeNull()
  })

  it('should start with 1,000 points', () => {
    renderModal()

    expect(amountInput().value).toBe('1,000')
  })

  it('should add the quick amount and show the balance after charging', () => {
    renderModal({ balance: 2_000 })

    fireEvent.click(screen.getByRole('button', { name: '+1만' }))

    expect(amountInput().value).toBe('11,000')
    expect(screen.getByText('13,000P')).not.toBeNull()
  })

  it('should block charging more than 100,000 at once', () => {
    renderModal()

    return readyChargeButton().then((button) => {
      fireEvent.click(screen.getByRole('button', { name: '+10만' }))

      expect(screen.getByRole('alert').textContent).toBe('한 번에 100,000포인트까지 충전할 수 있습니다.')
      expect(button.disabled).toBe(true)
    })
  })

  it('should show the charge notice from 안내보기', () => {
    renderModal()

    fireEvent.click(screen.getByRole('button', { name: '안내보기' }))

    expect(screen.getByRole('region', { name: '포인트 충전 안내' }).textContent).toContain('1,000포인트 단위로 충전할 수 있습니다')
  })

  it('should close from the X button', () => {
    const onClose = vi.fn()
    renderModal({ onClose })

    fireEvent.click(screen.getByRole('button', { name: '닫기' }))

    expect(onClose).toHaveBeenCalled()
  })

  it('should send the amount 5,000 when 포인트 충전하기 is clicked with 5,000', async () => {
    chargePointsMock.mockResolvedValue({ amount: 5_000, balance: 5_000 })
    renderModal()
    chooseFiveThousand()

    fireEvent.click(await readyChargeButton())

    await waitFor(() => expect(chargePointsMock).toHaveBeenCalledWith(5_000, expect.any(String)))
  })

  it('should send a UUID key with the charge when 포인트 충전하기 is clicked', async () => {
    chargePointsMock.mockResolvedValue({ amount: 1_000, balance: 1_000 })
    renderModal()

    fireEvent.click(await readyChargeButton())

    await waitFor(() => expect(chargePointsMock).toHaveBeenCalledTimes(1))
    expect(chargePointsMock.mock.calls[0][1]).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/)
  })

  it('should pass the new balance to onCharged when the charge succeeds', async () => {
    chargePointsMock.mockResolvedValue({ amount: 5_000, balance: 17_000 })
    const onCharged = vi.fn()
    renderModal({ balance: 12_000, onCharged })
    chooseFiveThousand()

    fireEvent.click(await readyChargeButton())

    await waitFor(() => expect(onCharged).toHaveBeenCalledWith(17_000))
  })

  it('should disable the charge button while the charge request is pending', async () => {
    chargePointsMock.mockReturnValue(new Promise(() => {}))
    renderModal()

    fireEvent.click(await readyChargeButton())

    await waitFor(() => expect(chargeButton().disabled).toBe(true))
  })
})
