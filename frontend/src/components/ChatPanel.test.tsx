import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchFollowStatus } from '../api/follows.ts'
import { fetchMe } from '../api/members.ts'
import { ApiError } from '../api/client.ts'
import ChatPanel from './ChatPanel.tsx'
import styles from './ChatPanel.module.css'
import type { ChatMessage } from './useChat.ts'

vi.mock('../api/members.ts', () => ({ fetchMe: vi.fn() }))
vi.mock('../api/follows.ts', () => ({ fetchFollowStatus: vi.fn(), follow: vi.fn(), unfollow: vi.fn() }))
// 팝업 안쪽은 DonationModal.test.tsx가 본다. 여기서는 열렸는지만 본다
vi.mock('./DonationModal.tsx', () => ({ default: () => <div role="dialog" aria-label="후원 팝업" /> }))

const fetchMeMock = vi.mocked(fetchMe)
const fetchFollowStatusMock = vi.mocked(fetchFollowStatus)

class FakeWebSocket {
  static instances: FakeWebSocket[] = []
  static readonly OPEN = 1
  readonly OPEN = FakeWebSocket.OPEN
  readyState = FakeWebSocket.OPEN
  listeners = new Map<string, Array<(event: { data: string }) => void>>()
  sent: string[] = []
  readonly url: string

  constructor(url: string) {
    this.url = url
    FakeWebSocket.instances.push(this)
  }

  addEventListener(type: string, listener: (event: { data: string }) => void) {
    const listeners = this.listeners.get(type) ?? []
    listeners.push(listener)
    this.listeners.set(type, listeners)
  }

  send(data: string) {
    this.sent.push(data)
  }

  close() {}

  open() {
    this.emit('open')
  }

  disconnect() {
    this.readyState = 3
    this.emit('close')
  }

  private emit(type: 'open' | 'close') {
    for (const listener of this.listeners.get(type) ?? []) {
      listener({ data: '' })
    }
  }

  receive(message: ChatMessage
    | { type: 'DONATION'; nickname: string; amount: number; text: string; badge: null; sentAt: number }) {
    for (const listener of this.listeners.get('message') ?? []) {
      listener({ data: JSON.stringify(message) })
    }
  }
}

function renderPanel(live = true) {
  return render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={['/channels/7']}>
        <Routes>
          <Route path="/channels/7" element={<ChatPanel channelId={7} live={live} onClose={vi.fn()} />} />
          <Route path="/login" element={<p>로그인 화면</p>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  fetchMeMock.mockReset()
  fetchFollowStatusMock.mockReset()
  FakeWebSocket.instances.length = 0
  vi.stubGlobal('WebSocket', FakeWebSocket)
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

function openRetry() {
  act(() => { vi.advanceTimersByTime(1000) })
  expect(FakeWebSocket.instances).toHaveLength(2)
  const socket = FakeWebSocket.instances[1]!
  act(() => socket.open())
  return socket
}

async function openMemberChat() {
  fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER' })
  fetchFollowStatusMock.mockResolvedValue({ following: false })
  renderPanel()
  await screen.findByRole('textbox', { name: '채팅 입력' })
  vi.useFakeTimers()
  vi.spyOn(Math, 'random').mockReturnValue(0)
  return FakeWebSocket.instances[0]!
}

describe('ChatPanel', () => {
  it('should show the welcome notice above the chat list without mixing it into the messages', async () => {
    const socket = await openMemberChat()

    act(() => socket.receive({ type: 'CHAT', nickname: '별이', text: '안녕', badge: null, sentAt: 1 }))

    const welcome = screen.getByText('채팅방에 오신 것을 환영합니다!')
    const log = screen.getByLabelText('채팅').querySelector('[aria-live]') as HTMLElement
    expect([
      welcome.compareDocumentPosition(log) & Node.DOCUMENT_POSITION_FOLLOWING,
      Array.from(log.children).map((line) => line.textContent),
    ]).toEqual([Node.DOCUMENT_POSITION_FOLLOWING, ['별이안녕']])
  })

  it('should show a login prompt instead of a message input when an anonymous visitor opens the channel page', async () => {
    fetchMeMock.mockRejectedValue(new ApiError(401, { code: 'UNAUTHENTICATED', message: '로그인이 필요합니다' }))

    renderPanel()

    fireEvent.click(await screen.findByRole('link', { name: '로그인하고 채팅에 참여하세요' }))

    expect(await screen.findByText('로그인 화면')).not.toBeNull()
    expect(screen.queryByRole('textbox', { name: '채팅 입력' })).toBeNull()
  })

  it('should clear the input and show the sent message at the end of the chat list when a member presses Enter', async () => {
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER' })
    renderPanel()
    const input = await screen.findByRole('textbox', { name: '채팅 입력' })
    const socket = FakeWebSocket.instances[0]!
    fireEvent.change(input, { target: { value: '안녕' } })
    fireEvent.submit(input.closest('form')!)
    act(() => socket.receive({ type: 'CHAT', nickname: '하늘', text: '안녕', badge: null, sentAt: 1 }))

    expect(socket.sent).toEqual(['{"text":"안녕"}'])
    expect((input as HTMLInputElement).value).toBe('')
    expect(screen.getByText('안녕')).not.toBeNull()
  })

  it('should render the server-echoed member message after existing messages when a member submits a message through the WebSocket', async () => {
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER' })
    renderPanel()
    const input = await screen.findByRole('textbox', { name: '채팅 입력' })
    const socket = FakeWebSocket.instances[0]!
    act(() => socket.receive({ type: 'CHAT', nickname: '하늘', text: '기존 메시지', badge: null, sentAt: 1 }))

    fireEvent.change(input, { target: { value: '새 메시지' } })
    fireEvent.submit(input.closest('form')!)
    act(() => socket.receive({ type: 'CHAT', nickname: '하늘', text: '새 메시지', badge: null, sentAt: 2 }))

    expect(socket.sent).toEqual(['{"text":"새 메시지"}'])
    expect(Array.from(screen.getByLabelText('채팅').querySelector('[aria-live="polite"]')!.children).map((message) => message.textContent)).toEqual([
      '하늘기존 메시지',
      '하늘새 메시지',
    ])
  })

  it('should replace the message input with the login prompt after receiving LOGIN_REQUIRED', async () => {
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER' })
    renderPanel()
    await screen.findByRole('textbox', { name: '채팅 입력' })
    const socket = FakeWebSocket.instances[0]!
    act(() => socket.receive({ type: 'ERROR', code: 'LOGIN_REQUIRED', message: '로그인이 필요합니다', badge: null }))

    expect(screen.queryByRole('textbox', { name: '채팅 입력' })).toBeNull()
    expect(screen.getByRole('link', { name: '로그인하고 채팅에 참여하세요' })).not.toBeNull()
  })

  it('should open the donation popup from 후원하기 when a member watches a live channel', async () => {
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER' })
    fetchFollowStatusMock.mockResolvedValue({ following: false })
    renderPanel()

    fireEvent.click(await screen.findByRole('button', { name: '후원하기' }))

    expect(screen.getByRole('dialog', { name: '후원 팝업' })).not.toBeNull()
  })

  it('should open the donation popup outside the chat form so the popup form is not nested', async () => {
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER' })
    fetchFollowStatusMock.mockResolvedValue({ following: false })
    renderPanel()

    fireEvent.click(await screen.findByRole('button', { name: '후원하기' }))

    expect(screen.getByRole('dialog', { name: '후원 팝업' }).closest('form')).toBeNull()
  })

  it('should send the typed message when a member clicks 채팅', async () => {
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER' })
    renderPanel()
    const input = await screen.findByRole('textbox', { name: '채팅 입력' })
    const socket = FakeWebSocket.instances[0]!
    fireEvent.change(input, { target: { value: '안녕' } })

    fireEvent.click(screen.getByRole('button', { name: '채팅' }))

    expect(socket.sent).toEqual(['{"text":"안녕"}'])
  })

  it('should show a donate button under the login prompt when the visitor is not logged in', async () => {
    fetchMeMock.mockRejectedValue(new ApiError(401, { code: 'UNAUTHENTICATED', message: '로그인이 필요합니다' }))
    fetchFollowStatusMock.mockRejectedValue(new ApiError(401, { code: 'UNAUTHENTICATED', message: '로그인이 필요합니다' }))
    renderPanel()

    fireEvent.click(await screen.findByRole('button', { name: '후원하기' }))

    expect(await screen.findByText('로그인 화면')).not.toBeNull()
  })

  it('should show the streamer badge beside only the nickname of the marked message in a mixed chat list', () => {
    fetchMeMock.mockRejectedValue(new ApiError(401, { code: 'UNAUTHENTICATED', message: '로그인이 필요합니다' }))
    renderPanel()
    const socket = FakeWebSocket.instances[0]!

    act(() => {
      socket.receive({ type: 'CHAT', nickname: '하늘', text: '방송 시작', badge: 'STREAMER', sentAt: 1 })
      socket.receive({ type: 'CHAT', nickname: '시청자', text: '안녕하세요', badge: null, sentAt: 2 })
    })

    const streamerRow = screen.getByText('방송 시작').closest('p')!
    const viewerRow = screen.getByText('안녕하세요').closest('p')!
    const badge = within(streamerRow).getByText('스트리머')
    expect(badge.previousElementSibling).toBe(within(streamerRow).getByText('하늘'))
    expect(within(viewerRow).queryByText('스트리머')).toBeNull()
  })

  it("should show the rate limit message in the sending connection's chat list and keep the input enabled", async () => {
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER' })
    renderPanel()
    const input = await screen.findByRole('textbox', { name: '채팅 입력' })
    const socket = FakeWebSocket.instances[0]!

    act(() => socket.receive({ type: 'ERROR', code: 'RATE_LIMITED', message: '잠시 후 다시 보내 주세요', badge: null }))

    const chat = within(screen.getByRole('complementary', { name: '채팅' }))
    expect(chat.getByRole('status').textContent).toBe('잠시 후 다시 보내 주세요')
    expect(chat.getByRole('textbox', { name: '채팅 입력' })).toBe(input)
    expect(input).toHaveProperty('disabled', false)
  })

  it('should show the reconnecting notice after the server closes the socket and hide it after the next socket opens', async () => {
    const socket = await openMemberChat()

    act(() => socket.disconnect())
    expect(screen.getByRole('status').textContent).toBe('다시 연결하는 중…')

    openRetry()
    expect(screen.queryByText('다시 연결하는 중…')).toBeNull()
  })

  it('should stay read only and receive messages after reconnecting following LOGIN_REQUIRED', async () => {
    const socket = await openMemberChat()
    act(() => socket.receive({ type: 'ERROR', code: 'LOGIN_REQUIRED', message: '로그인이 필요합니다', badge: null }))
    expect(screen.queryByRole('textbox', { name: '채팅 입력' })).toBeNull()

    act(() => socket.disconnect())
    const reconnected = openRetry()
    act(() => reconnected.receive({ type: 'CHAT', nickname: '하늘', text: '다시 받은 메시지', badge: null }))

    expect(screen.getByText('다시 받은 메시지')).not.toBeNull()
    expect(screen.queryByRole('textbox', { name: '채팅 입력' })).toBeNull()
  })

  it('should display RATE_LIMITED and keep the input enabled on the reconnected socket', async () => {
    const socket = await openMemberChat()
    act(() => socket.disconnect())
    const reconnected = openRetry()

    act(() => reconnected.receive({
      type: 'ERROR', code: 'RATE_LIMITED', message: '잠시 후 다시 보내 주세요', badge: null,
    }))

    expect(screen.getByRole('status').textContent).toBe('잠시 후 다시 보내 주세요')
    expect(screen.getByRole('textbox', { name: '채팅 입력' })).toHaveProperty('disabled', false)
  })

  it('should distinguish a formatted donation with a message from ordinary chat', () => {
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER' })
    renderPanel()
    const socket = FakeWebSocket.instances[0]!

    act(() => {
      socket.receive({ type: 'CHAT', nickname: '하늘', text: '안녕하세요', badge: null, sentAt: 1 })
      socket.receive({ type: 'DONATION', nickname: '별빛', amount: 1000, text: '응원해요', badge: null, sentAt: 2 })
    })

    const row = screen.getByText('별빛님이 1,000P 후원').parentElement!
    expect(within(row).getByText('응원해요')).toBeTruthy()
    expect(row.className).toContain(styles.donation)
    expect(screen.getByText('안녕하세요').parentElement?.className).toContain(styles.message)
  })

  it('should omit the message line when a donation has empty text', () => {
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER' })
    renderPanel()

    act(() => FakeWebSocket.instances[0]!.receive({
      type: 'DONATION', nickname: '별빛', amount: 100, text: '', badge: null, sentAt: 1,
    }))

    const row = screen.getByText('별빛님이 100P 후원').parentElement!
    expect(row.children).toHaveLength(1)
  })

  it('이모지를 고르면 입력칸에 붙는다', async () => {
    await openMemberChat()
    const input = screen.getByRole('textbox', { name: '채팅 입력' }) as HTMLInputElement
    fireEvent.change(input, { target: { value: '안녕' } })

    fireEvent.click(screen.getByRole('button', { name: '이모티콘' }))
    fireEvent.click(screen.getByRole('button', { name: '😀' }))

    expect(input.value).toBe('안녕😀')
  })
})
