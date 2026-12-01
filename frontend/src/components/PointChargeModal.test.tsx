import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { chargePoints } from '../api/points.ts'
import PointChargeModal from './PointChargeModal.tsx'

vi.mock('../api/points.ts', () => ({ chargePoints: vi.fn(), fetchPointBalance: vi.fn() }))

const chargePointsMock = vi.mocked(chargePoints)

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
  return screen.getByRole('button', { name: '포인트 충전하기' }) as HTMLButtonElement
}

// 1,000에서 시작하므로 +1천을 네 번 누르면 5,000
function chooseFiveThousand() {
  for (let i = 0; i < 4; i++) fireEvent.click(screen.getByRole('button', { name: '+1천' }))
}

describe('PointChargeModal', () => {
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

    fireEvent.click(screen.getByRole('button', { name: '+10만' }))

    expect(screen.getByRole('alert').textContent).toBe('한 번에 100,000포인트까지 충전할 수 있습니다.')
    expect(chargeButton().disabled).toBe(true)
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

    fireEvent.click(chargeButton())

    await waitFor(() => expect(chargePointsMock).toHaveBeenCalledWith(5_000, expect.any(String)))
  })

  it('should send a UUID key with the charge when 포인트 충전하기 is clicked', async () => {
    chargePointsMock.mockResolvedValue({ amount: 1_000, balance: 1_000 })
    renderModal()

    fireEvent.click(chargeButton())

    await waitFor(() => expect(chargePointsMock).toHaveBeenCalledTimes(1))
    expect(chargePointsMock.mock.calls[0][1]).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/)
  })

  it('should pass the new balance to onCharged when the charge succeeds', async () => {
    chargePointsMock.mockResolvedValue({ amount: 5_000, balance: 17_000 })
    const onCharged = vi.fn()
    renderModal({ balance: 12_000, onCharged })
    chooseFiveThousand()

    fireEvent.click(chargeButton())

    await waitFor(() => expect(onCharged).toHaveBeenCalledWith(17_000))
  })

  it('should disable the charge button while the charge request is pending', async () => {
    chargePointsMock.mockReturnValue(new Promise(() => {}))
    renderModal()

    fireEvent.click(chargeButton())

    await waitFor(() => expect(chargeButton().disabled).toBe(true))
  })
})
