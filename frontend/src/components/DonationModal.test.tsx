import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client.ts'
import { donate } from '../api/donations.ts'
import { fetchChargeOptions, fetchPointBalance } from '../api/points.ts'
import DonationModal from './DonationModal.tsx'

vi.mock('../api/donations.ts', () => ({ donate: vi.fn() }))
vi.mock('../api/points.ts', () => ({ chargePoints: vi.fn(), fetchChargeOptions: vi.fn(), fetchPointBalance: vi.fn() }))

const donateMock = vi.mocked(donate)
const fetchPointBalanceMock = vi.mocked(fetchPointBalance)

afterEach(() => {
  cleanup()
  vi.resetAllMocks()
})

// balance가 null이면 보유 포인트 읽기가 실패한다
function renderModal({ balance = 1_000, onClose = () => {} }: { balance?: number | null; onClose?: () => void } = {}) {
  vi.mocked(fetchChargeOptions).mockResolvedValue({ methods: [], freeCharge: true })
  if (balance === null) fetchPointBalanceMock.mockRejectedValue(new ApiError(500, null))
  else fetchPointBalanceMock.mockResolvedValue({ balance })
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={queryClient}>
      <DonationModal channelId={7} onClose={onClose} />
    </QueryClientProvider>,
  )
  return queryClient
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/

// donate를 부를 때마다 넘긴 키(네 번째 인자)
function sentKeys(): unknown[] {
  return donateMock.mock.calls.map((call) => call[3])
}

function amountInput() {
  return screen.getByLabelText('후원할 포인트') as HTMLInputElement
}

function donateButton() {
  return screen.getByRole('button', { name: '후원하기' }) as HTMLButtonElement
}

// 보유 포인트를 읽은 뒤 금액을 넣는다
async function typeAmount(text: string) {
  await screen.findByText(/^[\d,]+P$/)
  fireEvent.change(amountInput(), { target: { value: text } })
}

describe('DonationModal', () => {
  it('should show the hold balance read when the popup opens', async () => {
    renderModal({ balance: 12_000 })

    expect(await screen.findByText('12,000P')).not.toBeNull()
  })

  it('should send the channel id, the amount and the message when 후원하기 is clicked', async () => {
    donateMock.mockResolvedValue({ donationId: 1, amount: 300, balance: 700 })
    renderModal()
    await typeAmount('300')
    fireEvent.change(screen.getByLabelText('메시지'), { target: { value: '화이팅' } })

    fireEvent.click(donateButton())

    await waitFor(() => expect(donateMock).toHaveBeenCalledWith(7, 300, '화이팅', expect.any(String)))
  })

  it('should update the cached balance and close the popup when the donation succeeds', async () => {
    donateMock.mockResolvedValue({ donationId: 1, amount: 300, balance: 700 })
    const onClose = vi.fn()
    const queryClient = renderModal({ onClose })
    await typeAmount('300')

    fireEvent.click(donateButton())

    await waitFor(() => expect(onClose).toHaveBeenCalled())
    expect(queryClient.getQueryData(['points'])).toEqual({ balance: 700 })
  })

  it('should disable 후원하기 while the donation request is pending', async () => {
    donateMock.mockReturnValue(new Promise(() => {}))
    renderModal()
    await typeAmount('300')

    fireEvent.click(donateButton())

    await waitFor(() => expect(donateButton().disabled).toBe(true))
  })

  it('should show 보유 포인트가 부족합니다 and 충전하기 when the amount is larger than the balance', async () => {
    renderModal({ balance: 200 })

    await typeAmount('300')

    expect(screen.getByText('보유 포인트가 부족합니다')).not.toBeNull()
    expect(screen.getByRole('button', { name: '충전하기' })).not.toBeNull()
  })

  it('should open the charge popup when 충전하기 is clicked', async () => {
    renderModal({ balance: 200 })
    await typeAmount('300')

    fireEvent.click(screen.getByRole('button', { name: '충전하기' }))

    expect(screen.getByRole('dialog', { name: '포인트 충전하기' })).not.toBeNull()
  })

  it('should show 보유 포인트가 부족합니다 and 충전하기 when the server rejects with POINT_INSUFFICIENT', async () => {
    donateMock.mockRejectedValue(
      new ApiError(409, { code: 'POINT_INSUFFICIENT', message: '보유 포인트가 부족합니다' }),
    )
    renderModal()
    await typeAmount('300')

    fireEvent.click(donateButton())

    expect(await screen.findByText('보유 포인트가 부족합니다')).not.toBeNull()
    expect(screen.getByRole('button', { name: '충전하기' })).not.toBeNull()
  })

  it('should keep the popup open with the server message when the donation is rejected with DONATION_NOT_LIVE', async () => {
    donateMock.mockRejectedValue(
      new ApiError(409, { code: 'DONATION_NOT_LIVE', message: '방송 중인 채널에만 후원할 수 있습니다' }),
    )
    const onClose = vi.fn()
    renderModal({ onClose })
    await typeAmount('300')

    fireEvent.click(donateButton())

    expect(await screen.findByText('방송 중인 채널에만 후원할 수 있습니다')).not.toBeNull()
    expect([screen.queryByRole('dialog', { name: '후원하기' }) !== null, onClose.mock.calls.length]).toEqual([true, 0])
  })

  it('should show - and disable 후원하기 when the balance request fails', async () => {
    renderModal({ balance: null })

    expect(await screen.findByText('-')).not.toBeNull()
    expect(donateButton().disabled).toBe(true)
  })

  it('should send a new key when the popup is reopened after a successful donation and 후원하기 is clicked again', async () => {
    donateMock.mockResolvedValue({ donationId: 1, amount: 300, balance: 700 })
    const onClose = vi.fn()
    renderModal({ onClose })
    await typeAmount('300')
    fireEvent.click(donateButton())
    await waitFor(() => expect(onClose).toHaveBeenCalled())
    cleanup()

    renderModal()
    await typeAmount('300')
    fireEvent.click(donateButton())

    await waitFor(() => expect(donateMock).toHaveBeenCalledTimes(2))
    const [first, second] = sentKeys()
    expect([first, second]).toEqual([expect.stringMatching(UUID), expect.stringMatching(UUID)])
    expect(second).not.toBe(first)
  })

  it('should send the same key when 후원하기 is clicked again after a request that got no response', async () => {
    donateMock.mockRejectedValueOnce(new TypeError('Failed to fetch'))
    donateMock.mockResolvedValueOnce({ donationId: 1, amount: 300, balance: 700 })
    renderModal()
    await typeAmount('300')
    fireEvent.click(donateButton())
    await waitFor(() => expect(donateButton().disabled).toBe(false))

    fireEvent.click(donateButton())

    await waitFor(() => expect(donateMock).toHaveBeenCalledTimes(2))
    const [first, second] = sentKeys()
    expect(first).toMatch(UUID)
    expect(second).toBe(first)
  })

  it('should send a new key when 후원하기 is clicked again after the server rejects with DONATION_NOT_LIVE', async () => {
    donateMock.mockRejectedValueOnce(
      new ApiError(409, { code: 'DONATION_NOT_LIVE', message: '방송 중인 채널에만 후원할 수 있습니다' }),
    )
    donateMock.mockResolvedValueOnce({ donationId: 1, amount: 300, balance: 700 })
    renderModal()
    await typeAmount('300')
    fireEvent.click(donateButton())
    await screen.findByText('방송 중인 채널에만 후원할 수 있습니다')

    fireEvent.click(donateButton())

    await waitFor(() => expect(donateMock).toHaveBeenCalledTimes(2))
    const [first, second] = sentKeys()
    expect([first, second]).toEqual([expect.stringMatching(UUID), expect.stringMatching(UUID)])
    expect(second).not.toBe(first)
  })

  it('should send a new key when the amount is changed after a request that got no response', async () => {
    donateMock.mockRejectedValueOnce(new TypeError('Failed to fetch'))
    donateMock.mockResolvedValueOnce({ donationId: 1, amount: 400, balance: 600 })
    renderModal()
    await typeAmount('300')
    fireEvent.click(donateButton())
    await waitFor(() => expect(donateButton().disabled).toBe(false))

    fireEvent.change(amountInput(), { target: { value: '400' } })
    fireEvent.click(donateButton())

    await waitFor(() => expect(donateMock).toHaveBeenCalledTimes(2))
    const [first, second] = sentKeys()
    expect([first, second]).toEqual([expect.stringMatching(UUID), expect.stringMatching(UUID)])
    expect(second).not.toBe(first)
  })

  it('should show 잠시 후 다시 시도해 주세요 in the donation popup when the server responds with POINT_RATE_LIMITED', async () => {
    const message = '잠시 후 다시 시도해 주세요'
    donateMock.mockRejectedValue(new ApiError(429, { code: 'POINT_RATE_LIMITED', message }))
    renderModal()
    await typeAmount('300')

    fireEvent.click(donateButton())

    const alert = await screen.findByRole('alert')
    const popup = screen.getByRole('dialog', { name: '후원하기' })
    expect([alert.textContent, popup.contains(alert)]).toEqual([message, true])
  })

  it('should donate once when another amount is chosen and 후원하기 is clicked again while the request is pending', async () => {
    donateMock.mockReturnValue(new Promise(() => {}))
    renderModal({ balance: 5_000 })
    await typeAmount('300')
    fireEvent.click(donateButton())
    await waitFor(() => expect(donateButton().disabled).toBe(true))

    fireEvent.click(screen.getByRole('button', { name: '+1천' }))
    fireEvent.click(donateButton())

    await waitFor(() => expect(donateButton().disabled).toBe(true))
    expect(donateMock).toHaveBeenCalledTimes(1)
  })

  it('should disable the amount, clear, quick add and message inputs while the request is pending', async () => {
    donateMock.mockReturnValue(new Promise(() => {}))
    renderModal()
    await typeAmount('300')

    fireEvent.click(donateButton())

    await waitFor(() => expect(donateButton().disabled).toBe(true))
    const controls = [
      amountInput(),
      screen.getByLabelText<HTMLInputElement>('메시지'),
      ...['후원할 포인트 지우기', '+100', '+500', '+1천', '+5천', '+1만'].map((name) =>
        screen.getByRole<HTMLButtonElement>('button', { name }),
      ),
    ]
    expect(controls.map((control) => control.disabled)).toEqual(controls.map(() => true))
    expect(screen.getByRole<HTMLButtonElement>('button', { name: '닫기' }).disabled).toBe(false)
  })

  it('should stay locked when the charge popup is opened and closed while the request is pending', async () => {
    donateMock.mockReturnValue(new Promise(() => {}))
    const queryClient = renderModal()
    await typeAmount('300')
    fireEvent.click(donateButton())
    await waitFor(() => expect(donateButton().disabled).toBe(true))
    act(() => { queryClient.setQueryData(['points'], { balance: 200 }) })
    fireEvent.click(await screen.findByRole('button', { name: '충전하기' }))
    act(() => { queryClient.setQueryData(['points'], { balance: 5_000 }) })
    fireEvent.click(screen.getByRole('button', { name: '닫기' }))

    fireEvent.click(donateButton())

    expect([amountInput().value, amountInput().disabled, donateButton().disabled]).toEqual(['300', true, true])
    expect(donateMock).toHaveBeenCalledTimes(1)
  })

  it('should send the same key when 후원하기 is clicked again after a 429 that is not POINT_RATE_LIMITED', async () => {
    const message = '요청이 너무 많습니다. 잠시 후 다시 시도해 주세요'
    donateMock.mockRejectedValueOnce(new ApiError(429, { code: 'RATE_LIMITED', message }))
    donateMock.mockResolvedValueOnce({ donationId: 1, amount: 300, balance: 700 })
    renderModal()
    await typeAmount('300')
    fireEvent.click(donateButton())
    await screen.findByText(message)

    fireEvent.click(donateButton())

    await waitFor(() => expect(donateMock).toHaveBeenCalledTimes(2))
    const [first, second] = sentKeys()
    expect(first).toMatch(UUID)
    expect(second).toBe(first)
  })

  it('should send a new key when 후원하기 is clicked again after POINT_RATE_LIMITED', async () => {
    const message = '잠시 후 다시 시도해 주세요'
    donateMock.mockRejectedValueOnce(new ApiError(429, { code: 'POINT_RATE_LIMITED', message }))
    donateMock.mockResolvedValueOnce({ donationId: 1, amount: 300, balance: 700 })
    renderModal()
    await typeAmount('300')
    fireEvent.click(donateButton())
    await screen.findByText(message)

    fireEvent.click(donateButton())

    await waitFor(() => expect(donateMock).toHaveBeenCalledTimes(2))
    const [first, second] = sentKeys()
    expect([first, second]).toEqual([expect.stringMatching(UUID), expect.stringMatching(UUID)])
    expect(second).not.toBe(first)
  })
})
