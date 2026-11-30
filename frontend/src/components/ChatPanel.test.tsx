import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchMe } from '../api/members.ts'
import { ApiError } from '../api/client.ts'
import ChatPanel from './ChatPanel.tsx'
import { useChat, type ChatMessage } from './useChat.ts'

vi.mock('../api/members.ts', () => ({ fetchMe: vi.fn() }))
vi.mock('./useChat.ts', () => ({ useChat: vi.fn() }))

const fetchMeMock = vi.mocked(fetchMe)
const useChatMock = vi.mocked(useChat)

function renderPanel() {
  return render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={['/channels/7']}>
        <Routes>
          <Route path="/channels/7" element={<ChatPanel channelId={7} onClose={vi.fn()} />} />
          <Route path="/login" element={<p>로그인 화면</p>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  fetchMeMock.mockReset()
  useChatMock.mockReset().mockReturnValue({ messages: [], send: vi.fn() })
})

afterEach(cleanup)

describe('ChatPanel', () => {
  it('should show a login prompt instead of a message input when an anonymous visitor opens the channel page', async () => {
    fetchMeMock.mockRejectedValue(new ApiError(401, { code: 'UNAUTHENTICATED', message: '로그인이 필요합니다' }))

    renderPanel()

    fireEvent.click(await screen.findByRole('link', { name: '로그인하고 채팅에 참여하세요' }))

    expect(await screen.findByText('로그인 화면')).not.toBeNull()
    expect(screen.queryByRole('textbox', { name: '채팅 입력' })).toBeNull()
  })

  it('should clear the input and show the sent message at the end of the chat list when a member presses Enter', async () => {
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER' })
    let messages: ChatMessage[] = []
    const send = vi.fn((text: string) => {
      messages = [...messages, { type: 'CHAT', nickname: '하늘', text, badge: null, sentAt: 1 }]
    })
    useChatMock.mockImplementation(() => ({ messages, send }))
    const { rerender } = renderPanel()
    const input = await screen.findByRole('textbox', { name: '채팅 입력' })
    fireEvent.change(input, { target: { value: '안녕' } })
    fireEvent.submit(input.closest('form')!)
    rerender(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter initialEntries={['/channels/7']}>
          <Routes>
            <Route path="/channels/7" element={<ChatPanel channelId={7} onClose={vi.fn()} />} />
            <Route path="/login" element={<p>로그인 화면</p>} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )

    expect(send).toHaveBeenCalledWith('안녕')
    expect((input as HTMLInputElement).value).toBe('')
    expect(screen.getByText('안녕')).not.toBeNull()
  })
})
