import { act, cleanup, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useChat, type ChatDonationMessage, type ChatMessage } from '../components/useChat.ts'
import OverlayDonationsPage, { DONATION_ALERT_MS } from './OverlayDonationsPage.tsx'

vi.mock('../components/useChat.ts', () => ({ useChat: vi.fn() }))

const useChatMock = vi.mocked(useChat)
let messages: (ChatMessage | ChatDonationMessage)[] = []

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
  useChatMock.mockReset()
  useChatMock.mockImplementation(() => ({ messages, send: vi.fn(), loginRequired: false, reconnecting: false }))
  vi.useFakeTimers()
})

afterEach(() => {
  cleanup()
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
})
