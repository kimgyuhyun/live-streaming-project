import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchAlertSettings, type DonationAlertSettings } from '../api/donationAlertSettings.ts'
import { useChat, type ChatDonationMessage, type ChatMessage } from '../components/useChat.ts'
import OverlayTtsPage from './OverlayTtsPage.tsx'

vi.mock('../api/donationAlertSettings.ts', () => ({ fetchAlertSettings: vi.fn() }))
vi.mock('../components/useChat.ts', () => ({ useChat: vi.fn() }))

const fetchSettings = vi.mocked(fetchAlertSettings)
const speak = vi.fn<(utterance: SpeechSynthesisUtterance) => void>()
const cancel = vi.fn()
const voice = { name: 'Google 한국의', lang: 'ko-KR' }
const initial: DonationAlertSettings = {
  soundEnabled: true, soundVolume: 70, ttsEnabled: true, ttsVolume: 54, ttsRate: 'FASTER',
}
let messages: (ChatDonationMessage | ChatMessage)[]

function page() {
  return (
    <MemoryRouter initialEntries={['/overlay/7/tts']}>
      <Routes>
        <Route path="/overlay/:channelId/tts" element={<OverlayTtsPage />} />
      </Routes>
    </MemoryRouter>
  )
}

function donation(nickname: string, text?: string): ChatDonationMessage {
  return { type: 'DONATION', nickname, amount: 1000, text, badge: null }
}

async function receive(rerender: (ui: ReturnType<typeof page>) => void, ...incoming: typeof messages) {
  messages = [...messages, ...incoming]
  await act(async () => rerender(page()))
}

function start() {
  fireEvent.click(screen.getByRole('button', { name: '시작', exact: true }))
}

function signal(index: number, event: 'onend' | 'onerror') {
  const utterance = speak.mock.calls[index][0]
  utterance[event]?.call(utterance, {} as SpeechSynthesisErrorEvent)
}

beforeEach(() => {
  messages = []
  vi.mocked(useChat).mockImplementation(() => ({ messages, send: vi.fn(), loginRequired: false, reconnecting: false }))
  fetchSettings.mockReset().mockResolvedValue(initial)
  speak.mockReset()
  cancel.mockReset()
  vi.stubGlobal('speechSynthesis', { speak, cancel, getVoices: () => [voice] })
  vi.stubGlobal('SpeechSynthesisUtterance', function (this: { text: string }, text: string) {
    this.text = text
  })
  vi.useFakeTimers()
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

describe('OverlayTtsPage', () => {
  it('should ignore donations that arrived before the start button was pressed', async () => {
    const { rerender } = render(page())
    expect(screen.getByRole('button', { name: '시작', exact: true })).toBeTruthy()
    await receive(rerender, donation('먼저'))
    expect(speak).not.toHaveBeenCalled()

    start()
    await receive(rerender, donation('나중'))

    expect(speak).toHaveBeenCalledTimes(1)
    expect(speak).toHaveBeenCalledWith(expect.objectContaining({ text: '나중님이 1,000P 후원' }))
  })

  it('should speak a donation with its message in Korean at the configured volume and speed', async () => {
    const { rerender } = render(page())
    start()

    await receive(rerender, donation('철수', '응원해요'))

    expect(speak).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({
      text: '철수님이 1,000P 후원. 응원해요', voice, lang: 'ko-KR', volume: 0.54, rate: 1.6,
    }))
  })

  it('should wait for the first utterance to end before reading the next donation', async () => {
    const { rerender } = render(page())
    start()
    await receive(rerender, donation('첫째'), donation('둘째'))
    expect(speak).toHaveBeenCalledTimes(1)
    expect(speak).toHaveBeenNthCalledWith(1, expect.objectContaining({ text: '첫째님이 1,000P 후원' }))

    await act(async () => signal(0, 'onend'))

    expect(speak).toHaveBeenCalledTimes(2)
    expect(speak).toHaveBeenNthCalledWith(2, expect.objectContaining({ text: '둘째님이 1,000P 후원' }))
  })

  it('should read the next donation when speech ends with an error', async () => {
    const { rerender } = render(page())
    start()
    await receive(rerender, donation('첫째'), donation('둘째'))

    await act(async () => signal(0, 'onerror'))

    expect(speak).toHaveBeenCalledTimes(2)
    expect(speak).toHaveBeenNthCalledWith(2, expect.objectContaining({ text: '둘째님이 1,000P 후원' }))
  })

  it('should cancel timed out speech at thirty seconds and read the next donation once', async () => {
    const { rerender } = render(page())
    start()
    await receive(rerender, donation('첫째'), donation('둘째'))
    const lateEnd = speak.mock.calls[0][0].onend
    const initialCancels = cancel.mock.calls.length
    await act(async () => { await vi.advanceTimersByTimeAsync(29_999) })
    expect(speak).toHaveBeenCalledTimes(1)
    expect(cancel).toHaveBeenCalledTimes(initialCancels)

    await act(async () => { await vi.advanceTimersByTimeAsync(1) })
    expect(cancel).toHaveBeenCalledTimes(initialCancels + 1)
    expect(speak).toHaveBeenCalledTimes(2)
    expect(speak).toHaveBeenNthCalledWith(2, expect.objectContaining({ text: '둘째님이 1,000P 후원' }))

    await act(async () => lateEnd?.call(speak.mock.calls[0][0], {} as SpeechSynthesisEvent))
    await act(async () => { await vi.advanceTimersByTimeAsync(1) })
    expect(speak).toHaveBeenCalledTimes(2)
    expect(cancel).toHaveBeenCalledTimes(initialCancels + 1)
  })

  it('should skip speech when TTS is disabled in the current settings', async () => {
    fetchSettings.mockResolvedValueOnce({ ...initial, ttsEnabled: false })
    const { rerender } = render(page())
    start()
    await receive(rerender, donation('건너뜀'), donation('읽기'))

    expect(fetchSettings).toHaveBeenCalledTimes(2)
    expect(speak).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({ text: '읽기님이 1,000P 후원' }))
  })

  it('should ignore ordinary chat messages after starting speech', async () => {
    const { rerender } = render(page())
    start()
    await receive(rerender, { type: 'CHAT', nickname: '하늘', text: '안녕', badge: null }, donation('후원자'))

    expect(fetchSettings).toHaveBeenCalledExactlyOnceWith(7)
    expect(speak).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({ text: '후원자님이 1,000P 후원' }))
  })

  it('should use the default volume and rate when settings lookup fails', async () => {
    fetchSettings.mockRejectedValueOnce(new Error('no network'))
    const { rerender } = render(page())
    start()

    await receive(rerender, donation('철수'))

    expect(speak).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({ volume: 0.7, rate: 1 }))
  })

  it('should show the unsupported notice and hide start when speech is unavailable', () => {
    vi.stubGlobal('speechSynthesis', undefined)

    render(page())

    expect(screen.getByText('이 브라우저는 음성 읽기를 지원하지 않습니다')).toBeTruthy()
    expect(screen.queryByRole('button', { name: '시작', exact: true })).toBeNull()
  })

  it('should apply the settings fetched for each donation without reopening the page', async () => {
    fetchSettings.mockResolvedValueOnce({ ...initial, ttsVolume: 90, ttsRate: 'FAST' })
    const { rerender } = render(page())
    start()
    await receive(rerender, donation('첫째'), donation('둘째'))
    expect(fetchSettings).toHaveBeenCalledExactlyOnceWith(7)

    await act(async () => signal(0, 'onend'))

    expect(fetchSettings.mock.calls).toEqual([[7], [7]])
    expect(speak).toHaveBeenNthCalledWith(1, expect.objectContaining({ volume: 0.9, rate: 1.3 }))
    expect(speak).toHaveBeenNthCalledWith(2, expect.objectContaining({ volume: 0.54, rate: 1.6 }))
  })
})
