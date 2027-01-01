import { act, cleanup, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchAlertSettings, type DonationAlertSettings } from '../api/donationAlertSettings.ts'
import { useChat, type ChatDonationMessage, type ChatHide, type ChatMessage } from '../components/useChat.ts'
import OverlayDonationsPage, { DONATION_ALERT_MS } from './OverlayDonationsPage.tsx'

vi.mock('../components/useChat.ts', () => ({ useChat: vi.fn() }))
vi.mock('../api/donationAlertSettings.ts', () => ({ fetchAlertSettings: vi.fn() }))

const useChatMock = vi.mocked(useChat)
const fetchSettings = vi.mocked(fetchAlertSettings)
const soundOn: DonationAlertSettings = {
  soundEnabled: true, soundVolume: 40, ttsEnabled: true, ttsVolume: 70, ttsRate: 'NORMAL',
}
const startTone = vi.fn()
const gain = { value: 0 }
let messages: (ChatMessage | ChatDonationMessage)[] = []
let hides: ChatHide[] = []

function donation(nickname: string, amount: number, text?: string): ChatDonationMessage {
  return { type: 'DONATION', nickname, amount, text, badge: null }
}

function page() {
  return (
    <MemoryRouter initialEntries={['/overlay/7/donations']}>
      <Routes>
        <Route path="/overlay/:channelId/donations" element={<OverlayDonationsPage />} />
      </Routes>
    </MemoryRouter>
  )
}

// 채팅 연결로 메시지가 더 들어온 것처럼 훅의 반환값을 늘리고 다시 그린다
function receive(rerender: (ui: ReturnType<typeof page>) => void, ...next: (ChatMessage | ChatDonationMessage)[]) {
  messages = [...messages, ...next]
  act(() => rerender(page()))
}

beforeEach(() => {
  messages = []
  hides = []
  fetchSettings.mockReset().mockResolvedValue(soundOn)
  startTone.mockReset()
  gain.value = 0
  vi.stubGlobal('AudioContext', class {
    currentTime = 0
    destination = {}
    state = 'running'
    createGain = () => ({ gain, connect: vi.fn() })
    createOscillator = () => ({ frequency: { value: 0 }, start: startTone, stop: vi.fn(), connect: vi.fn() })
    close = async () => {}
  })
  useChatMock.mockReset()
  useChatMock.mockImplementation(() => ({ messages, hides, send: vi.fn(), onRejected: vi.fn(), reopen: vi.fn(), loginRequired: false, reconnecting: false }))
  vi.useFakeTimers()
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

describe('OverlayDonationsPage', () => {
  it('should listen to the chat room of channel 7', () => {
    render(page())

    expect(useChatMock).toHaveBeenCalledWith(7)
  })

  it('should show the alert with nickname, amount and message when a donation arrives', () => {
    const { rerender } = render(page())

    receive(rerender, donation('별이', 1000, '응원해요'))

    expect(screen.getByRole('status').textContent).toBe('별이님이 1,000P 후원응원해요')
  })

  it('should not show an alert for chat messages', () => {
    const { rerender } = render(page())

    receive(rerender, { type: 'CHAT', nickname: '하늘', text: '안녕', badge: null })

    expect(screen.queryByRole('status')).toBeNull()
  })

  it('should show the second donation only after the first alert has been shown for its full time', () => {
    const { rerender } = render(page())
    receive(rerender, donation('별이', 1000), donation('달이', 500))
    const first = screen.getByRole('status').textContent

    act(() => {
      vi.advanceTimersByTime(DONATION_ALERT_MS)
    })

    expect([first, screen.getByRole('status').textContent]).toEqual(['별이님이 1,000P 후원', '달이님이 500P 후원'])
  })

  it('should clear the alert when no donation is waiting after the alert time', () => {
    const { rerender } = render(page())
    receive(rerender, donation('별이', 1000))

    act(() => {
      vi.advanceTimersByTime(DONATION_ALERT_MS)
    })

    expect(screen.queryByRole('status')).toBeNull()
  })

  it('should play one alert tone at gain 0.4 when sound is enabled at 40 percent', async () => {
    const { rerender } = render(page())
    receive(rerender, donation('별이', 1000))
    await act(async () => {})

    expect(startTone).toHaveBeenCalledTimes(1)
    expect(gain.value).toBe(0.4)
  })

  it('should stay silent when sound is disabled for an alert', async () => {
    fetchSettings.mockResolvedValueOnce({ ...soundOn, soundEnabled: false })
    const { rerender } = render(page())
    receive(rerender, donation('별이', 1000))
    await act(async () => {})

    expect(fetchSettings).toHaveBeenCalledExactlyOnceWith(7)
    expect(screen.getByRole('status').textContent).toBe('별이님이 1,000P 후원')
    expect(startTone).not.toHaveBeenCalled()
  })

  it('should look up settings for each alert and stay silent after sound is turned off', async () => {
    fetchSettings.mockResolvedValueOnce(soundOn).mockResolvedValueOnce({ ...soundOn, soundEnabled: false })
    const { rerender } = render(page())
    receive(rerender, donation('별이', 1000), donation('달이', 500))
    await act(async () => {})

    expect(fetchSettings).toHaveBeenCalledExactlyOnceWith(7)
    expect(startTone).toHaveBeenCalledTimes(1)

    await act(async () => { await vi.advanceTimersByTimeAsync(5000) })

    expect(fetchSettings.mock.calls).toEqual([[7], [7]])
    expect(screen.getByRole('status').textContent).toBe('달이님이 500P 후원')
    expect(startTone).toHaveBeenCalledTimes(1)
  })

  it('should play the default alert tone at gain 0.7 when settings lookup fails', async () => {
    fetchSettings.mockRejectedValueOnce(new Error('no network'))
    const { rerender } = render(page())
    receive(rerender, donation('별이', 1000))
    await act(async () => {})

    expect(startTone).toHaveBeenCalledTimes(1)
    expect(gain.value).toBe(0.7)
  })

  it('should play the default alert tone once when a deferred settings fetch stays pending through the five second alert and then rejects', async () => {
    let rejectOld!: (error: Error) => void
    const oldResponse = new Promise<DonationAlertSettings>((_resolve, reject) => { rejectOld = reject })
    fetchSettings.mockReturnValueOnce(oldResponse)
    const playedVolumes: number[] = []
    startTone.mockImplementation(() => { playedVolumes.push(gain.value) })
    const { rerender } = render(page())
    receive(rerender, donation('별이', 1000), donation('달이', 500))

    await act(async () => { await vi.advanceTimersByTimeAsync(4999) })
    expect(fetchSettings).toHaveBeenCalledExactlyOnceWith(7)
    expect(screen.getByRole('status').textContent).toBe('별이님이 1,000P 후원')
    expect(playedVolumes).toEqual([])

    await act(async () => { await vi.advanceTimersByTimeAsync(1) })
    expect(screen.getByRole('status').textContent).toBe('달이님이 500P 후원')
    expect(fetchSettings.mock.calls).toEqual([[7], [7]])
    await act(async () => { rejectOld(new Error('lookup failed after the alert')) })

    expect(playedVolumes).toEqual([0.7, 0.4])
  })

  it('should display each alert for exactly five seconds in arrival order', () => {
    const { rerender } = render(page())
    receive(rerender, donation('별이', 1000), donation('달이', 500))
    act(() => { vi.advanceTimersByTime(4999) })
    expect(screen.getByRole('status').textContent).toBe('별이님이 1,000P 후원')

    act(() => { vi.advanceTimersByTime(1) })
    expect(screen.getByRole('status').textContent).toBe('달이님이 500P 후원')

    act(() => { vi.advanceTimersByTime(5000) })
    expect(screen.queryByRole('status')).toBeNull()
  })

  // HIDE를 받은 훅처럼 그 회원의 글을 빼고 사건을 더한다. 다시 그리기는 다음 receive가 한다
  function hideMember(memberId: number) {
    messages = messages.filter((message) => message.memberId !== memberId)
    hides = [...hides, { type: 'HIDE', memberId }]
  }

  it("should stop the current alert, drop the member's waiting donation and show the next member when HIDE arrives", () => {
    const { rerender } = render(page())
    receive(rerender, { ...donation('철수', 1000), memberId: 31 }, { ...donation('철수', 2000), memberId: 31 },
      { ...donation('민수', 500), memberId: 32 })
    expect(screen.getByRole('status').textContent).toBe('철수님이 1,000P 후원')

    hideMember(31)
    receive(rerender)

    expect(screen.getByRole('status').textContent).toBe('민수님이 500P 후원')
    act(() => { vi.advanceTimersByTime(DONATION_ALERT_MS) })
    expect(screen.queryByRole('status')).toBeNull()
  })

  // HIDE와 새 후원이 한 번에 그려져도 새 후원은 남아야 한다
  it('should show a new donation from the same member when it arrives after HIDE', () => {
    const { rerender } = render(page())
    receive(rerender, { ...donation('철수', 1000), memberId: 31 })

    hideMember(31)
    receive(rerender, { ...donation('철수', 700), memberId: 31 })

    expect(screen.getByRole('status').textContent).toBe('철수님이 700P 후원')
  })
})
