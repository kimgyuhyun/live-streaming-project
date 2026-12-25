import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchMe } from '../api/members.ts'
import {
  fetchDonationHistory,
  type HistoryMonth,
  type HistoryPage,
} from '../api/pointHistory.ts'
import { cancelPayment, chargePoints, completePayment, fetchChargeOptions, fetchPointBalance, type PaymentCompletionResponse } from '../api/points.ts'
import MyPointsPage from './MyPointsPage.tsx'

vi.mock('../api/members.ts', () => ({ fetchMe: vi.fn() }))
vi.mock('../api/points.ts', () => ({
  fetchPointBalance: vi.fn(), fetchChargeOptions: vi.fn(), chargePoints: vi.fn(), completePayment: vi.fn(), cancelPayment: vi.fn(),
}))
vi.mock('../api/pointHistory.ts', () => ({ fetchChargeHistory: charges, fetchDonationHistory: vi.fn() }))

type ChargeFixture = {
  id: string
  chargedAt: string
  amount: number
  balanceAfter: number | null
  paymentId: string | null
  method: 'KAKAOPAY' | 'TOSSPAYMENTS' | 'NICEPAYMENTS' | 'FREE'
  status: 'CREDITED' | 'CANCELLING' | 'CANCELLED' | 'REJECTING' | 'REJECTED'
  cancellable?: boolean
  cancelFailed?: boolean
}

const charges = vi.hoisted(() =>
  vi.fn<(period: HistoryMonth, cursor?: string, signal?: AbortSignal) => Promise<HistoryPage<ChargeFixture>>>(),
)
const donations = vi.mocked(fetchDonationHistory)
const emptyPage = { items: [], hasMore: false }
const decemberInKorea = new Date('2026-11-30T15:30:00Z')

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(decemberInKorea)
  vi.mocked(fetchMe).mockResolvedValue({ id: 42, email: 'viewer@example.test', nickname: '시청자', role: 'MEMBER', profileImage: null })
  vi.mocked(fetchPointBalance).mockResolvedValue({ balance: 12000 })
  vi.mocked(fetchChargeOptions).mockResolvedValue({ methods: [], freeCharge: true })
  charges.mockResolvedValue(emptyPage)
  donations.mockResolvedValue(emptyPage)
})

afterEach(() => {
  cleanup()
  vi.resetAllMocks()
  vi.useRealTimers()
})

function renderPage(initialEntry = '/me/points') {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[initialEntry]}><MyPointsPage /></MemoryRouter>
    </QueryClientProvider>,
  )
}

function charge(id: number): ChargeFixture {
  return {
    id: `L-${id}`, chargedAt: '2026-11-30T15:02:03Z', amount: id * 1000, balanceAfter: 50000,
    paymentId: null, method: 'FREE', status: 'CREDITED',
  }
}

function rows(label: string) {
  return within(screen.getByRole('table', { name: label })).getAllByRole('row').slice(1)
}

async function showCharges() {
  fireEvent.click(await screen.findByRole('tab', { name: '충전 내역' }))
}

function select(label: '연도' | '월', value: string) {
  fireEvent.change(screen.getByRole('combobox', { name: label }), { target: { value } })
}

describe('MyPointsPage', () => {
  const paymentId = '5077e64341b842e893afb00441551066'
  const refundableCharge = { ...charge(5), paymentId, method: 'KAKAOPAY' as const, cancellable: true }

  it('should ask for confirmation and show cancelled with the reduced balance when refund succeeds', async () => {
    charges.mockResolvedValue({ items: [refundableCharge, charge(4)], hasMore: false })
    vi.mocked(cancelPayment).mockImplementation(async () => {
      charges.mockResolvedValue({
        items: [{ ...refundableCharge, status: 'CANCELLED', cancellable: false }, charge(4)],
        hasMore: false,
      })
      vi.mocked(fetchPointBalance).mockResolvedValue({ balance: 7000 })
      return { paymentId, status: 'CANCELLED', amount: 5000, balance: 7000 }
    })
    renderPage()
    await showCharges()
    await screen.findByRole('cell', { name: '4,000P' })
    expect(within(rows('충전 내역')[1]).queryByRole('button', { name: '취소' })).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: '취소' }))
    const dialog = screen.getByRole('dialog')
    expect(within(dialog).getByText('5,000포인트 충전을 취소할까요?')).toBeTruthy()
    expect(cancelPayment).not.toHaveBeenCalled()
    fireEvent.click(within(dialog).getByRole('button', { name: '확인' }))
    expect(cancelPayment).toHaveBeenCalledExactlyOnceWith(paymentId, expect.stringMatching(/^[\da-f-]{36}$/i))
    expect(await screen.findByText('취소됨')).toBeTruthy()
    expect(within(screen.getByRole('region', { name: '보유 포인트' })).getByText(/7,000/)).toBeTruthy()
  })

  it('should keep the charge unchanged when the member dismisses the confirmation', async () => {
    charges.mockResolvedValue({ items: [refundableCharge], hasMore: false })
    renderPage()
    await showCharges()
    fireEvent.click(await screen.findByRole('button', { name: '취소' }))
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '취소' }))
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(screen.getByText('충전 완료')).toBeTruthy()
    expect(cancelPayment).not.toHaveBeenCalled()
  })

  it('should hide cancellation for a credited paid charge marked ineligible in history', async () => {
    charges.mockResolvedValue({ items: [{ ...refundableCharge, cancellable: false }], hasMore: false })
    renderPage()
    await showCharges()
    await screen.findByText('충전 완료')
    expect(within(rows('충전 내역')[0]).queryByRole('button', { name: '취소' })).toBeNull()
  })

  it('should poll charge history every five seconds only while a cancellation is pending and show the released failure', async () => {
    vi.useRealTimers()
    vi.useFakeTimers({ shouldAdvanceTime: true })
    vi.setSystemTime(decemberInKorea)
    const pending = { ...refundableCharge, status: 'CANCELLING' as const, cancellable: false }
    charges.mockResolvedValue({ items: [pending], hasMore: false })
    renderPage()
    await showCharges()
    await screen.findByText('취소 중')
    expect(charges).toHaveBeenCalledTimes(1)
    await act(async () => vi.advanceTimersByTimeAsync(4800))
    expect(charges).toHaveBeenCalledTimes(1)
    await act(async () => vi.advanceTimersByTimeAsync(300))
    expect(charges).toHaveBeenCalledTimes(2)
    charges.mockResolvedValue({ items: [{ ...refundableCharge, cancelFailed: true }], hasMore: false })
    await act(async () => vi.advanceTimersByTimeAsync(5100))
    expect(charges).toHaveBeenCalledTimes(3)
    expect(await screen.findByText('취소하지 못했습니다')).toBeTruthy()
    await act(async () => vi.advanceTimersByTimeAsync(5100))
    expect(charges).toHaveBeenCalledTimes(3)
  })

  it('should start the next fetch at 5000 milliseconds and keep the prior fetch count at 4999 milliseconds while cancellation is pending', async () => {
    charges.mockResolvedValue({
      items: [{ ...refundableCharge, status: 'CANCELLING', cancellable: false }],
      hasMore: false,
    })
    renderPage()
    const chargeTab = await screen.findByRole('tab', { name: '충전 내역' })
    vi.useRealTimers()
    vi.useFakeTimers()
    vi.setSystemTime(decemberInKorea)
    fireEvent.click(chargeTab)
    await act(async () => vi.advanceTimersByTimeAsync(0))
    expect(charges).toHaveBeenCalledTimes(1)
    await act(async () => vi.advanceTimersByTimeAsync(4999))
    expect(charges).toHaveBeenCalledTimes(1)
    await act(async () => vi.advanceTimersByTimeAsync(1))
    expect(charges).toHaveBeenCalledTimes(2)
  })

  it('should keep polling charge history when the cancellation endpoint returns CANCELLING and the first history refresh fails', async () => {
    charges.mockResolvedValueOnce({ items: [refundableCharge], hasMore: false })
    charges.mockRejectedValueOnce(new Error('History temporarily unavailable'))
    charges.mockResolvedValue({
      items: [{ ...refundableCharge, status: 'CANCELLED', cancellable: false }], hasMore: false,
    })
    vi.mocked(cancelPayment).mockImplementation(async () => {
      vi.mocked(fetchPointBalance).mockResolvedValue({ balance: 7000 })
      return { paymentId, status: 'CANCELLING', amount: 5000, balance: 7000 }
    })
    renderPage()
    await showCharges()
    fireEvent.click(await screen.findByRole('button', { name: '취소' }))

    vi.useRealTimers()
    vi.useFakeTimers()
    vi.setSystemTime(decemberInKorea)
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '확인' }))
    await act(async () => vi.advanceTimersByTimeAsync(0))
    expect(charges).toHaveBeenCalledTimes(2)
    const row = within(rows('충전 내역')[0])
    const showedPending = row.queryByText('취소 중') !== null
    const hidCancelButton = row.queryByRole('button', { name: '취소' }) === null

    await act(async () => vi.advanceTimersByTimeAsync(5_000))
    expect(charges).toHaveBeenCalledTimes(3)
    expect(showedPending).toBe(true)
    expect(hidCancelButton).toBe(true)
    await act(async () => vi.advanceTimersByTimeAsync(1))
    expect(screen.getByText('취소됨')).toBeTruthy()
    await act(async () => vi.advanceTimersByTimeAsync(5_000))
    expect(charges).toHaveBeenCalledTimes(3)
  })

  it('should show charge columns in order with Korean payment methods and statuses when the charge tab is opened', async () => {
    charges.mockResolvedValue({
      items: [
        { ...charge(1), method: 'KAKAOPAY', status: 'CREDITED' },
        { ...charge(2), method: 'TOSSPAYMENTS', status: 'CANCELLING' },
        { ...charge(3), method: 'NICEPAYMENTS', status: 'CANCELLED' },
        charge(4),
        { ...charge(5), id: 'P-5', method: 'KAKAOPAY', status: 'REJECTING' },
        { ...charge(6), id: 'P-6', method: 'TOSSPAYMENTS', status: 'REJECTED' },
      ],
      hasMore: false,
    })
    renderPage()
    await showCharges()
    await screen.findByRole('cell', { name: '1,000P' })

    const headers = within(screen.getByRole('table', { name: '충전 내역' })).getAllByRole('columnheader')
    expect(headers.map((header) => header.textContent)).toEqual([
      '충전일시', '구분', '충전 포인트', '충전 후 보유 포인트', '상태',
    ])
    expect(rows('충전 내역').map((row) => [row.children[1].textContent, row.children[4].textContent])).toEqual([
      ['카카오페이', '충전 완료'], ['토스페이먼츠', '취소 중'], ['나이스페이먼츠', '취소됨'], ['무료', '충전 완료'],
      ['카카오페이', '취소 중'], ['토스페이먼츠', '취소됨'],
    ])
  })

  it('should show a dash in the balance column when an automatic cancellation has no resulting balance', async () => {
    charges.mockResolvedValue({
      items: [{ ...charge(7), id: 'P-7', method: 'KAKAOPAY', status: 'REJECTED', balanceAfter: null }],
      hasMore: false,
    })
    renderPage()
    await showCharges()
    await screen.findByRole('cell', { name: '7,000P' })

    expect(within(rows('충전 내역')[0]).getAllByRole('cell')[3].textContent).toBe('-')
  })

  it('should show the rejected payment in the open charge history when mobile confirmation returns REJECTED after the first history response', async () => {
    const paymentId = '5077e64341b842e893afb00441551066'
    let finishPayment!: (result: PaymentCompletionResponse) => void
    vi.mocked(completePayment).mockReturnValueOnce(new Promise((resolve) => { finishPayment = resolve }))
    charges.mockResolvedValueOnce({ items: [charge(1)], hasMore: false })
    renderPage('/me/points?paymentId=' + paymentId)
    await waitFor(() => expect(completePayment).toHaveBeenCalledExactlyOnceWith(paymentId))
    await showCharges()
    await screen.findByRole('cell', { name: '1,000P' })
    expect(charges).toHaveBeenCalledTimes(1)
    expect(screen.queryByRole('cell', { name: '취소됨' })).toBeNull()

    charges.mockResolvedValue({
      items: [{ ...charge(5), id: 'P-5', paymentId, method: 'KAKAOPAY', status: 'REJECTED', balanceAfter: null }, charge(1)],
      hasMore: false,
    })
    await act(async () => finishPayment({ paymentId, status: 'REJECTED', amount: 5_000, balance: 12_000, rejectReason: 'LIMIT' }))

    expect(await screen.findByText('보유 포인트가 1,000,000포인트를 넘게 되어 결제를 취소했습니다')).toBeTruthy()
    const cancelledCharge = await screen.findByRole('row', { name: /카카오페이 5,000P - 취소됨/ })
    expect(within(cancelledCharge).getByRole('cell', { name: '취소됨' })).toBeTruthy()
  })

  it('should show charge rows for the newly chosen month', async () => {
    charges.mockImplementation(async (period) => period.month === 11
      ? { items: [{ ...charge(2), chargedAt: '2026-11-29T15:02:03Z' }], hasMore: false }
      : emptyPage)
    renderPage()
    await showCharges()

    expect((screen.getByRole('combobox', { name: '월' }) as HTMLSelectElement).value).toBe('12')
    select('월', '11')

    expect(await screen.findByRole('cell', { name: '2,000P' })).not.toBeNull()
    expect(within(rows('충전 내역')[0]).getByRole('cell', { name: '50,000P' })).not.toBeNull()
    expect(rows('충전 내역')[0].textContent).toContain('2026. 11. 30.')
    expect(charges).toHaveBeenLastCalledWith({ year: 2026, month: 11 }, undefined, expect.any(AbortSignal))
  })

  it('should show sent donation details for the newly chosen year', async () => {
    donations.mockImplementation(async (period) => period.year === 2025
      ? {
          items: [{
            id: 1, donatedAt: '2025-12-11T01:00:00Z', amount: 300,
            channelId: 7, channelName: '해변 방송', message: '응원합니다',
          }],
          hasMore: false,
        }
      : emptyPage)
    renderPage()
    await screen.findByRole('tab', { name: '사용 내역' })

    select('연도', '2025')

    expect(await screen.findByRole('cell', { name: '해변 방송' })).not.toBeNull()
    expect(within(rows('사용 내역')[0]).getByRole('cell', { name: '후원' })).not.toBeNull()
    expect(within(rows('사용 내역')[0]).getByRole('cell', { name: '300P' })).not.toBeNull()
    expect(within(rows('사용 내역')[0]).getByRole('cell', { name: '응원합니다' })).not.toBeNull()
    expect(donations).toHaveBeenLastCalledWith({ year: 2025, month: 12 }, undefined, expect.any(AbortSignal))
  })

  it('should append the next twenty rows and hide load more after the last page', async () => {
    const first = Array.from({ length: 20 }, (_, index) => charge(40 - index))
    const last = Array.from({ length: 20 }, (_, index) => charge(20 - index))
    charges.mockImplementation(async (_period, cursor) => cursor === 'L-21'
      ? { items: last, hasMore: false }
      : { items: first, hasMore: true })
    renderPage()
    await showCharges()

    const more = await screen.findByRole('button', { name: '더 보기' })
    expect(rows('충전 내역')).toHaveLength(20)
    fireEvent.click(more)

    await screen.findByRole('cell', { name: '1,000P' })
    expect(rows('충전 내역').map((row) => row.children[2].textContent))
      .toEqual([...first, ...last].map(({ amount }) => `${amount.toLocaleString('ko-KR')}P`))
    expect(charges).toHaveBeenLastCalledWith({ year: 2026, month: 12 }, 'L-21', expect.any(AbortSignal))
    expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull()
  })

  it('should refresh charge history after a successful charge', async () => {
    charges.mockResolvedValueOnce(emptyPage).mockResolvedValueOnce({ items: [charge(1)], hasMore: false })
    vi.mocked(chargePoints).mockResolvedValue({ amount: 1000, balance: 13000 })
    renderPage()
    await showCharges()
    await screen.findByRole('cell', { name: '충전 내역이 없습니다.' })
    await screen.findByText('12,000P')

    fireEvent.click(screen.getByRole('button', { name: '충전하기' }))
    const button = screen.getByRole<HTMLButtonElement>('button', { name: /^(무료|포인트) 충전하기$/ })
    await waitFor(() => expect(button.disabled).toBe(false))
    fireEvent.click(button)

    expect(await screen.findByRole('cell', { name: '1,000P' })).not.toBeNull()
    expect(charges).toHaveBeenCalledTimes(2)
  })

  it('should show the charge empty message for an empty selected month', async () => {
    renderPage()
    await showCharges()

    select('월', '11')

    expect(await screen.findByRole('cell', { name: '충전 내역이 없습니다.' })).not.toBeNull()
    expect(charges).toHaveBeenLastCalledWith({ year: 2026, month: 11 }, undefined, expect.any(AbortSignal))
    expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull()
  })

  it('should show the usage empty message for an empty selected year and month', async () => {
    renderPage()
    await screen.findByRole('tab', { name: '사용 내역' })

    select('연도', '2025')
    select('월', '2')

    expect(await screen.findByRole('cell', { name: '사용 내역이 없습니다.' })).not.toBeNull()
    expect(donations).toHaveBeenLastCalledWith({ year: 2025, month: 2 }, undefined, expect.any(AbortSignal))
    expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull()
  })

  it('should start with the first page again when returning to a previously loaded month', async () => {
    charges.mockImplementation(async (period, cursor) => {
      if (period.month === 11) return emptyPage
      return cursor === 'L-2'
        ? { items: [charge(1)], hasMore: false }
        : { items: [charge(2)], hasMore: true }
    })
    renderPage()
    await showCharges()
    fireEvent.click(await screen.findByRole('button', { name: '더 보기' }))
    await screen.findByRole('cell', { name: '1,000P' })
    select('월', '11')
    await screen.findByRole('cell', { name: '충전 내역이 없습니다.' })

    select('월', '12')

    await screen.findByRole('cell', { name: '2,000P' })
    expect(screen.queryByRole('cell', { name: '1,000P' })).toBeNull()
    expect(charges).toHaveBeenLastCalledWith({ year: 2026, month: 12 }, undefined, expect.any(AbortSignal))
  })

  it('should show a fetch error instead of the empty message when history fails to load', async () => {
    donations.mockRejectedValue(new Error('offline'))
    renderPage()

    expect(await screen.findByRole('alert')).not.toBeNull()
    expect(screen.queryByText('사용 내역이 없습니다.')).toBeNull()
  })
})
