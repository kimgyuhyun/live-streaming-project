import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchMe } from '../api/members.ts'
import { ApiError } from '../api/client.ts'
import { chargePoints, fetchChargeOptions, fetchPointBalance } from '../api/points.ts'
import MyPointsPage from './MyPointsPage.tsx'

vi.mock('../api/members.ts', () => ({ fetchMe: vi.fn() }))
vi.mock('../api/points.ts', () => ({ fetchPointBalance: vi.fn(), fetchChargeOptions: vi.fn(), chargePoints: vi.fn() }))
vi.mock('../api/pointHistory.ts', () => ({
  fetchChargeHistory: vi.fn(async () => ({ items: [], hasMore: false })),
  fetchDonationHistory: vi.fn(async () => ({ items: [], hasMore: false })),
}))

const fetchMeMock = vi.mocked(fetchMe)
const fetchPointBalanceMock = vi.mocked(fetchPointBalance)
const chargePointsMock = vi.mocked(chargePoints)

function renderPage() {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MemoryRouter>
        <MyPointsPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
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
  fetchMeMock.mockResolvedValue({ id: 1, email: 'v@example.test', nickname: '시청자', role: 'MEMBER' })
  fetchPointBalanceMock.mockResolvedValue({ balance: 12_000 })
  vi.mocked(fetchChargeOptions).mockResolvedValue({ methods: [], freeCharge: true })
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
})
