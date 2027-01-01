import { cleanup, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useChat, type ChatDonationMessage, type ChatMessage } from '../components/useChat.ts'
import OverlayChatPage, { OVERLAY_CHAT_LIMIT } from './OverlayChatPage.tsx'

vi.mock('../components/useChat.ts', () => ({ useChat: vi.fn() }))

const useChatMock = vi.mocked(useChat)

function chat(nickname: string, text: string): ChatMessage {
  return { type: 'CHAT', nickname, text, badge: null }
}

function renderPage(messages: (ChatMessage | ChatDonationMessage)[]) {
  useChatMock.mockReturnValue({ messages, send: vi.fn(), onRejected: vi.fn(), reopen: vi.fn(), loginRequired: false, reconnecting: false, hides: [] })
  render(
    <MemoryRouter initialEntries={['/overlay/7/chat']}>
      <Routes>
        <Route path="/overlay/:channelId/chat" element={<OverlayChatPage />} />
      </Routes>
    </MemoryRouter>,
  )
}

function lines(): string[] {
  return screen.getAllByRole('listitem').map((item) => item.textContent ?? '')
}

beforeEach(() => {
  useChatMock.mockReset()
})

afterEach(cleanup)

describe('OverlayChatPage', () => {
  it('should listen to the chat room of channel 7', () => {
    renderPage([])

    expect(useChatMock).toHaveBeenCalledWith(7)
  })

  it('should show chat and donation messages in the order they arrived', () => {
    renderPage([chat('하늘', '안녕'), { type: 'DONATION', nickname: '별이', amount: 1000, text: '응원해요', badge: null }])

    expect(lines()).toEqual(['하늘안녕', '별이님이 1,000P 후원응원해요'])
  })

  it('should keep only the latest messages up to the limit', () => {
    const many = Array.from({ length: OVERLAY_CHAT_LIMIT + 1 }, (_, i) => chat('하늘', `메시지${i}`))

    renderPage(many)

    expect([lines().length, lines()[0]]).toEqual([OVERLAY_CHAT_LIMIT, '하늘메시지1'])
  })

  it('should not show server error notices', () => {
    renderPage([{ type: 'ERROR', code: 'RATE_LIMITED', message: '잠시 후 다시 보내 주세요', badge: null }])

    expect(screen.queryAllByRole('listitem')).toHaveLength(0)
  })
})
