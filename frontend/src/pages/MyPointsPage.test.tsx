import { type QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, useLocation } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchMe } from '../api/members.ts'
import { ApiError } from '../api/client.ts'
import { createQueryClient } from '../api/queryClient.ts'
import { chargePoints, fetchChargeOptions, fetchPointBalance } from '../api/points.ts'
import MyPointsPage from './MyPointsPage.tsx'

vi.mock('../api/members.ts', () => ({ fetchMe: vi.fn() }))
const { completePayment, startPayment, requestPayment } = vi.hoisted(() => ({
  completePayment: vi.fn(), startPayment: vi.fn(), requestPayment: vi.fn(),
}))
vi.mock('../api/points.ts', () => ({
  fetchPointBalance: vi.fn(), fetchChargeOptions: vi.fn(), chargePoints: vi.fn(), completePayment, startPayment,
}))
vi.mock('@portone/browser-sdk/v2', () => ({ requestPayment }))
vi.mock('../api/pointHistory.ts', () => ({
  fetchChargeHistory: vi.fn(async () => ({ items: [], hasMore: false })),
  fetchDonationHistory: vi.fn(async () => ({ items: [], hasMore: false })),
}))

const fetchMeMock = vi.mocked(fetchMe)
const fetchPointBalanceMock = vi.mocked(fetchPointBalance)
const chargePointsMock = vi.mocked(chargePoints)

function CurrentLocation() {
  const { pathname, search } = useLocation()
  return <output aria-label="현재 주소">{pathname}{search}</output>
}

function renderPage(initialEntry = '/me/points') {
  const client = createQueryClient({ queries: { retry: false } })
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[initialEntry]}>
        <MyPointsPage />
        <CurrentLocation />
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return client
}

// 이미 받은 값이 있는 채로 다시 조회하고, 그 결과가 화면에 그려질 때까지 기다린다
async function refetch(client: QueryClient, queryKey: readonly unknown[]) {
  await act(async () => {
    await client.invalidateQueries({ queryKey, exact: true })
    await new Promise((resolve) => setTimeout(resolve, 0))
  })
}

function balanceCard() {
  return screen.getByRole('region', { name: '보유 포인트' })
}

// 팝업은 1,000에서 시작하므로 +1천을 네 번 누르면 5,000
async function chargeFiveThousand() {
  for (let i = 0; i < 4; i++) fireEvent.click(screen.getByRole('button', { name: '+1천' }))
  const button = screen.getByRole<HTMLButtonElement>('button', { name: /^(무료|포인트) 충전하기$/ })
  await waitFor(() => expect(button.disabled).toBe(false))
  fireEvent.click(button)
}

beforeEach(() => {
  fetchMeMock.mockResolvedValue({ id: 1, email: 'v@example.test', nickname: '시청자', role: 'MEMBER', profileImage: null })
  fetchPointBalanceMock.mockResolvedValue({ balance: 12_000 })
  vi.mocked(fetchChargeOptions).mockResolvedValue({ methods: [], freeCharge: true })
})

describe('MyPointsPage KakaoPay return', () => {
  const paymentId = '5077e64341b842e893afb00441551066'
  const ready = { paymentId, status: 'READY', amount: 5_000, balance: 12_000 }
  const credited = { ...ready, status: 'CREDITED', balance: 17_000 }
  const pendingMessage = '결제를 확인하고 있습니다. 확인되면 포인트가 들어옵니다'
  const failureMessage = '결제가 완료되지 않았습니다. 다시 시도해 주세요'

  afterEach(() => vi.useRealTimers())

  function showsAboveBalance(message: HTMLElement) {
    expect(message.compareDocumentPosition(balanceCard()) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
  }

  it('should close the charge dialog and render the credited balance when KakaoPay completes within the popup', async () => {
    vi.mocked(fetchChargeOptions).mockResolvedValue({ methods: ['KAKAOPAY'], freeCharge: false })
    startPayment.mockResolvedValue({
      paymentId, amount: 5_000, orderName: '포인트 충전', storeId: 'store-x', channelKey: 'channel-x',
    })
    requestPayment.mockResolvedValue({ paymentId })
    completePayment.mockResolvedValue(credited)
    renderPage()
    expect(await screen.findByText('12,000P')).not.toBeNull()
    fireEvent.click(screen.getByRole('button', { name: '충전하기' }))
    expect(screen.getByRole('dialog')).not.toBeNull()
    fireEvent.click(await screen.findByLabelText('카카오페이'))

    await chargeFiveThousand()

    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(balanceCard().textContent).toContain('17,000P')
    expect(startPayment).toHaveBeenCalledWith(5_000, 'KAKAOPAY', expect.any(String))
    expect(requestPayment).toHaveBeenCalledTimes(1)
    expect(completePayment).toHaveBeenCalledExactlyOnceWith(paymentId)
  })

  it('should remove payment query parameters and show the credited result above the balance when returning from mobile payment', async () => {
    completePayment.mockResolvedValue(credited)
    renderPage('/me/points?paymentId=' + paymentId + '&tab=charge')

    await waitFor(() => expect(screen.getByLabelText('현재 주소').textContent).toBe('/me/points?tab=charge'))
    showsAboveBalance(await screen.findByText(/5,000포인트가 충전되었습니다/))
    expect(balanceCard().textContent).toContain('17,000P')
    expect(completePayment).toHaveBeenCalledExactlyOnceWith(paymentId)
  })

  it('should show pending above the balance and refresh the balance when a mobile return is credited on retry', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    completePayment.mockResolvedValueOnce(ready).mockResolvedValue(credited)
    renderPage('/me/points?paymentId=' + paymentId)

    showsAboveBalance(await screen.findByText(pendingMessage))
    expect(balanceCard().textContent).toContain('12,000P')
    await act(async () => vi.advanceTimersByTimeAsync(3_000))
    showsAboveBalance(await screen.findByText(/5,000포인트가 충전되었습니다/))
    expect(balanceCard().textContent).toContain('17,000P')
    expect(completePayment.mock.calls).toEqual([[paymentId], [paymentId]])
  })

  it('should preserve the latest balance when an older mobile payment response arrives after another charge completes', async () => {
    let finishPayment = (_result: typeof credited) => {}
    completePayment.mockReturnValueOnce(new Promise<typeof credited>((resolve) => { finishPayment = resolve }))
    fetchPointBalanceMock.mockResolvedValueOnce({ balance: 12_000 }).mockResolvedValue({ balance: 22_000 })
    chargePointsMock.mockResolvedValue({ amount: 5_000, balance: 22_000 })
    renderPage('/me/points?paymentId=' + paymentId)
    expect(await screen.findByText('12,000P')).not.toBeNull()
    await waitFor(() => expect(completePayment).toHaveBeenCalledExactlyOnceWith(paymentId))
    fireEvent.click(screen.getByRole('button', { name: '충전하기' }))
    await chargeFiveThousand()
    expect(await screen.findByText('22,000P')).not.toBeNull()

    await act(async () => finishPayment(credited))

    showsAboveBalance(await screen.findByText(/5,000포인트가 충전되었습니다/))
    expect(balanceCard().textContent).toContain('22,000P')
    await waitFor(() => expect(fetchPointBalanceMock).toHaveBeenCalledTimes(2))
  })

  it('should keep the new dialog open and preserve the latest balance when a dismissed dialog completes late', async () => {
    let finishPayment = (_result: typeof credited) => {}
    let finishCharge = (_result: { amount: number; balance: number }) => {}
    completePayment.mockReturnValueOnce(new Promise<typeof credited>((resolve) => { finishPayment = resolve }))
    chargePointsMock.mockReturnValueOnce(new Promise((resolve) => { finishCharge = resolve }))
    fetchPointBalanceMock.mockResolvedValueOnce({ balance: 12_000 }).mockResolvedValue({ balance: 22_000 })
    renderPage('/me/points?paymentId=' + paymentId)
    expect(await screen.findByText('12,000P')).not.toBeNull()
    await waitFor(() => expect(completePayment).toHaveBeenCalledExactlyOnceWith(paymentId))
    fireEvent.click(screen.getByRole('button', { name: '충전하기' }))
    await chargeFiveThousand()
    await waitFor(() => expect(chargePointsMock).toHaveBeenCalledTimes(1))
    fireEvent.click(screen.getByRole('button', { name: /^닫기$/ }))
    expect(screen.queryByRole('dialog')).toBeNull()
    await act(async () => finishPayment({ ...credited, balance: 22_000 }))
    expect(await screen.findByText('22,000P')).not.toBeNull()
    fireEvent.click(screen.getByRole('button', { name: '충전하기' }))
    const newDialog = screen.getByRole('dialog')

    await act(async () => finishCharge({ amount: 5_000, balance: 17_000 }))

    expect.soft(screen.queryByRole('dialog')).toBe(newDialog)
    expect.soft(balanceCard().textContent).toContain('22,000P')
    await waitFor(() => expect(fetchPointBalanceMock).toHaveBeenCalledTimes(2))
  })

  it('should remove payment query parameters and show the failure message without retrying when the mobile return contains an error code', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    completePayment.mockResolvedValue(ready)
    renderPage('/me/points?paymentId=' + paymentId + '&code=FAIL&message=external')

    showsAboveBalance(await screen.findByText(failureMessage))
    expect(screen.getByLabelText('현재 주소').textContent).toBe('/me/points')
    await act(async () => vi.advanceTimersByTimeAsync(15_000))
    expect(completePayment).toHaveBeenCalledExactlyOnceWith(paymentId)
    expect(balanceCard().textContent).toContain('12,000P')
  })

  it('should show pending above the balance when the confirmation of a mobile return gets no response', async () => {
    completePayment.mockRejectedValue(new TypeError('connection lost'))
    renderPage('/me/points?paymentId=' + paymentId)

    showsAboveBalance(await screen.findByText(pendingMessage))
  })

  it('should show the server message when the payment of a mobile return is not found', async () => {
    completePayment.mockRejectedValue(
      new ApiError(404, { code: 'PAYMENT_NOT_FOUND', message: '결제 내역을 찾을 수 없습니다' }),
    )
    renderPage('/me/points?paymentId=' + paymentId)

    showsAboveBalance(await screen.findByText('결제 내역을 찾을 수 없습니다'))
  })

  it('should show the failure message when a mobile return contains an error code and the confirmation gets no response', async () => {
    completePayment.mockRejectedValue(new TypeError('connection lost'))
    renderPage('/me/points?paymentId=' + paymentId + '&code=FAIL')

    showsAboveBalance(await screen.findByText(failureMessage))
  })
})

afterEach(() => {
  cleanup()
  vi.resetAllMocks()
})

describe('MyPointsPage', () => {
  it('should show the usage history first', async () => {
    renderPage()

    expect((await screen.findByRole('tab', { name: '사용 내역' })).getAttribute('aria-selected')).toBe('true')
    expect(await screen.findByText('사용 내역이 없습니다.')).not.toBeNull()
  })

  it('should show the charge history when that tab is chosen', async () => {
    renderPage()

    fireEvent.click(await screen.findByRole('tab', { name: '충전 내역' }))

    expect(await screen.findByText('충전 내역이 없습니다.')).not.toBeNull()
  })

  it('should open the charge popup from 충전하기', async () => {
    renderPage()
    await screen.findByText('12,000P')

    fireEvent.click(screen.getByRole('button', { name: '충전하기' }))

    expect(screen.getByRole('dialog', { name: '포인트 충전하기' })).not.toBeNull()
  })

  it('should ask to log in when not logged in', async () => {
    fetchMeMock.mockRejectedValue(new ApiError(401, null))
    renderPage()

    expect((await screen.findByRole('link', { name: '로그인' })).getAttribute('href')).toBe('/login')
  })

  it('should show the balance from the server', async () => {
    renderPage()

    expect(await screen.findByText('12,000P')).not.toBeNull()
  })

  it('should close the popup and show the balance increased by 5,000 when 5,000 is charged', async () => {
    chargePointsMock.mockResolvedValue({ amount: 5_000, balance: 17_000 })
    renderPage()
    await screen.findByText('12,000P')
    fireEvent.click(screen.getByRole('button', { name: '충전하기' }))

    await chargeFiveThousand()

    await waitFor(() => expect(screen.queryByRole('dialog', { name: '포인트 충전하기' })).toBeNull())
    expect(balanceCard().textContent).toContain('17,000P')
  })

  it('should keep the popup open with 보유 포인트는 1,000,000포인트를 넘을 수 없습니다 when the charge is rejected with POINT_BALANCE_LIMIT', async () => {
    chargePointsMock.mockRejectedValue(
      new ApiError(409, { code: 'POINT_BALANCE_LIMIT', message: '보유 포인트는 1,000,000포인트를 넘을 수 없습니다' }),
    )
    renderPage()
    await screen.findByText('12,000P')
    fireEvent.click(screen.getByRole('button', { name: '충전하기' }))

    await chargeFiveThousand()

    const dialog = screen.getByRole('dialog', { name: '포인트 충전하기' })
    await waitFor(() => expect(dialog.textContent).toContain('보유 포인트는 1,000,000포인트를 넘을 수 없습니다'))
    expect(screen.getByRole('dialog', { name: '포인트 충전하기' })).not.toBeNull()
  })

  it('should show - and disable 충전하기 when the balance request fails', async () => {
    fetchPointBalanceMock.mockRejectedValue(new ApiError(500, null))
    renderPage()

    await waitFor(() => expect(fetchPointBalanceMock).toHaveBeenCalled())
    await waitFor(() => expect(balanceCard().textContent).toContain('-'))
    expect((screen.getByRole('button', { name: '충전하기' }) as HTMLButtonElement).disabled).toBe(true)
  })

  it('should keep the charge popup open when a member refetch fails', async () => {
    const client = renderPage()
    await screen.findByText('12,000P')
    fireEvent.click(screen.getByRole('button', { name: '충전하기' }))
    fetchMeMock.mockRejectedValue(new TypeError('Failed to fetch'))

    await refetch(client, ['me'])

    expect(screen.queryByRole('dialog', { name: '포인트 충전하기' })).not.toBeNull()
  })

  it('should keep reading the balance after a member refetch fails', async () => {
    const client = renderPage()
    await screen.findByText('12,000P')
    fetchMeMock.mockRejectedValue(new TypeError('Failed to fetch'))
    await refetch(client, ['me'])
    fetchPointBalanceMock.mockResolvedValue({ balance: 9_000 })

    await refetch(client, ['points'])

    expect(screen.queryByText('9,000P')).not.toBeNull()
  })

  it('should read the history of another tab after a member refetch fails', async () => {
    const client = renderPage()
    await screen.findByText('12,000P')
    fetchMeMock.mockRejectedValue(new TypeError('Failed to fetch'))
    await refetch(client, ['me'])

    fireEvent.click(screen.getByRole('tab', { name: '충전 내역' }))

    expect(await screen.findByText('충전 내역이 없습니다.')).not.toBeNull()
  })

  it('should ask to log in when a member refetch answers 401', async () => {
    const client = renderPage()
    await screen.findByText('12,000P')
    fetchMeMock.mockRejectedValue(new ApiError(401, null))

    await refetch(client, ['me'])

    expect(screen.queryByRole('link', { name: '로그인' })).not.toBeNull()
    expect(screen.queryByRole('region', { name: '보유 포인트' })).toBeNull()
  })

  it('should keep asking to log in when a member refetch answers 401 and the next refetch fails with a network error', async () => {
    const client = renderPage()
    await screen.findByText('12,000P')
    fetchMeMock.mockRejectedValue(new ApiError(401, null))
    await refetch(client, ['me'])
    fetchMeMock.mockRejectedValue(new TypeError('Failed to fetch'))

    await refetch(client, ['me'])

    expect(screen.queryByRole('link', { name: '로그인' })).not.toBeNull()
    expect(screen.queryByRole('region', { name: '보유 포인트' })).toBeNull()
  })
})
