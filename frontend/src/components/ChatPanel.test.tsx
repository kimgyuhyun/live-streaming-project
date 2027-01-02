import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { restrictMember } from '../api/chatRestrictions.ts'
import { fetchFollowStatus } from '../api/follows.ts'
import { fetchMe } from '../api/members.ts'
import { ApiError } from '../api/client.ts'
import { createQueryClient } from '../api/queryClient.ts'
import ChatPanel from './ChatPanel.tsx'
import styles from './ChatPanel.module.css'
import type { ChatDonationMessage, ChatHide, ChatMessage } from './useChat.ts'

vi.mock('../api/members.ts', () => ({ fetchMe: vi.fn() }))
vi.mock('../api/studioTerms.ts', () => ({ fetchStudioTerms: vi.fn(async () => ({ agreed: true })) }))
vi.mock('../api/chatRestrictions.ts', () => ({ restrictMember: vi.fn(() => new Promise(() => {})) }))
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

  receive(message: ChatMessage | ChatDonationMessage | ChatHide | { type: 'RECENT'; messages: object[] }) {
    for (const listener of this.listeners.get('message') ?? []) {
      listener({ data: JSON.stringify(message) })
    }
  }
}

function SettingsTarget() {
  return <p>{useLocation().hash}</p>
}

function renderPanel(live = true, client = new QueryClient()) {
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={['/channels/7']}>
        <Routes>
          <Route path="/channels/7" element={<ChatPanel channelId={7} live={live} onClose={vi.fn()} />} />
          <Route path="/login" element={<p>로그인 화면</p>} />
          <Route path="/studio/broadcast/settings" element={<SettingsTarget />} />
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
  fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER', profileImage: null })
  fetchFollowStatusMock.mockResolvedValue({ following: false, notifying: false })
  renderPanel()
  await screen.findByRole('textbox', { name: '채팅 입력' })
  vi.useFakeTimers()
  vi.spyOn(Math, 'random').mockReturnValue(0)
  return FakeWebSocket.instances[0]!
}

// jsdom은 배치를 계산하지 않는다. 보이는 높이는 100, 한 줄은 20으로 정해 준다
function withLayout(list: HTMLElement) {
  Object.defineProperty(list, 'clientHeight', { configurable: true, get: () => 100 })
  Object.defineProperty(list, 'scrollHeight', { configurable: true, get: () => list.children.length * 20 })
  return list
}

function scrollTo(list: HTMLElement, top: number) {
  list.scrollTop = top
  fireEvent.scroll(list)
}

function chatLine(n: number): ChatMessage {
  return { type: 'CHAT', id: `100-${n}`, nickname: '하늘', text: `글 ${n}`, badge: null, sentAt: 100 }
}

describe('ChatPanel scroll', () => {
  async function openFilledChat() {
    const socket = await openMemberChat()
    const list = withLayout(screen.getByLabelText('채팅').querySelector<HTMLElement>('[aria-live]')!)
    act(() => socket.receive({ type: 'RECENT', messages: Array.from({ length: 50 }, (_, i) => chatLine(i)) }))
    return { socket, list }
  }

  it('should follow new messages when the list is near the bottom', async () => {
    const { socket, list } = await openFilledChat()
    expect(list.scrollTop).toBe(1000)
    scrollTo(list, 880)

    act(() => socket.receive(chatLine(50)))

    expect(list.scrollTop).toBe(1020)
  })

  it('should keep the scroll position when a message arrives while reading older messages', async () => {
    const { socket, list } = await openFilledChat()
    scrollTo(list, 300)

    act(() => socket.receive(chatLine(50)))

    expect(list.scrollTop).toBe(300)
  })

  it('should follow new messages again after scrolling back to the bottom', async () => {
    const { socket, list } = await openFilledChat()
    scrollTo(list, 300)
    scrollTo(list, 900)

    act(() => socket.receive(chatLine(50)))

    expect(list.scrollTop).toBe(1020)
  })

  it('should move to the bottom when my message arrives after sending it from older messages', async () => {
    const { socket, list } = await openFilledChat()
    scrollTo(list, 300)
    const input = screen.getByRole('textbox', { name: '채팅 입력' })
    fireEvent.change(input, { target: { value: '내 글' } })
    fireEvent.submit(input.closest('form')!)

    act(() => socket.receive({ ...chatLine(50), text: '내 글' }))

    expect(list.scrollTop).toBe(1020)
  })

  it('should keep the rows of remaining messages when the oldest messages are dropped', async () => {
    const socket = await openMemberChat()
    const list = screen.getByLabelText('채팅').querySelector<HTMLElement>('[aria-live]')!
    act(() => {
      for (let n = 0; n < 197; n++) socket.receive(chatLine(n))
      socket.receive({ type: 'CHAT', nickname: '하늘', text: '번호 없는 글', badge: null, sentAt: 100 })
      socket.receive({ type: 'DONATION', nickname: '별빛', amount: 1000, badge: null, sentAt: 100 })
      socket.receive({ type: 'ERROR', code: 'RATE_LIMITED', message: '잠시 후 다시 보내 주세요', badge: null })
    })
    const rows = Array.from(list.children)
    expect(rows).toHaveLength(200)

    act(() => {
      socket.receive(chatLine(197))
      socket.receive({ type: 'ERROR', code: 'RATE_LIMITED', message: '잠시 후 다시 보내 주세요', badge: null })
    })

    const remaining = Array.from(list.children).slice(0, 198)
    expect(remaining.map((row, i) => row === rows[i + 2])).toEqual(Array(198).fill(true))
  })
})

describe('ChatPanel sending', () => {
  const input = () => screen.getByRole<HTMLInputElement>('textbox', { name: '채팅 입력' })

  function submit(text: string) {
    fireEvent.change(input(), { target: { value: text } })
    fireEvent.submit(input().closest('form')!)
  }

  it('should keep the text and the scroll position when sending while disconnected', async () => {
    const socket = await openMemberChat()
    const list = withLayout(screen.getByLabelText('채팅').querySelector<HTMLElement>('[aria-live]')!)
    act(() => socket.receive({ type: 'RECENT', messages: Array.from({ length: 50 }, (_, i) => chatLine(i)) }))
    scrollTo(list, 300)
    act(() => socket.disconnect())

    submit('끊긴 동안 쓴 글')
    const next = openRetry()
    act(() => next.receive(chatLine(50)))

    expect(input().value).toBe('끊긴 동안 쓴 글')
    expect(list.scrollTop).toBe(300)
  })

  it('should send the kept text only when submitted again after reconnecting', async () => {
    const socket = await openMemberChat()
    act(() => socket.disconnect())
    submit('끊긴 동안 쓴 글')

    const next = openRetry()
    expect([...socket.sent, ...next.sent]).toEqual([])

    fireEvent.submit(input().closest('form')!)
    expect(next.sent).toEqual(['{"text":"끊긴 동안 쓴 글"}'])
    expect(input().value).toBe('')
  })

  it('should send 200 visible characters', async () => {
    const socket = await openMemberChat()

    submit('가'.repeat(200))

    expect(socket.sent).toEqual([JSON.stringify({ text: '가'.repeat(200) })])
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('should keep 201 visible characters with the reason until the text is edited', async () => {
    const socket = await openMemberChat()

    submit('가'.repeat(201))

    expect(socket.sent).toEqual([])
    expect(screen.getByRole('alert').textContent).toBe('메시지는 1~200자여야 합니다')
    expect(input().value).toBe('가'.repeat(201))

    fireEvent.change(input(), { target: { value: '가'.repeat(200) } })
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('should clear the reason when an emoji is picked', async () => {
    await openMemberChat()
    submit('가'.repeat(201))

    fireEvent.click(screen.getByRole('button', { name: '이모티콘' }))
    fireEvent.click(screen.getByRole('button', { name: '🔥' }))

    expect(input().value).toBe('가'.repeat(201) + '🔥')
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('should send 4000 UTF-8 bytes but keep 4001 bytes with the reason', async () => {
    const socket = await openMemberChat()
    const limit = ('😀' + '\u0301'.repeat(8)).repeat(200)
    const over = limit.slice(0, -1) + '\u20dd'

    submit(limit)
    submit(over)

    expect(socket.sent).toEqual([JSON.stringify({ text: limit })])
    expect(screen.getByRole('alert').textContent).toBe('메시지가 너무 깁니다. 이모지를 줄여 주세요')
    expect(input().value).toBe(over)
  })

  it('should not send when the text has only spaces', async () => {
    const socket = await openMemberChat()

    submit(' \u3000\u00a0 ')

    expect(socket.sent).toEqual([])
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('should keep the text without sending when it has only invisible characters', async () => {
    const socket = await openMemberChat()

    submit('\u200B\u3164')

    expect(socket.sent).toEqual([])
    expect(input().value).toBe('\u200B\u3164')
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('should send the text unchanged when invisible characters accompany visible ones', async () => {
    const socket = await openMemberChat()

    submit('👨\u200D👩\u200D👧\u200D👦\u200B')

    expect(socket.sent).toEqual([JSON.stringify({ text: '👨\u200D👩\u200D👧\u200D👦\u200B' })])
  })

  it('should send only the letter when thousands of spaces surround it', async () => {
    const socket = await openMemberChat()

    submit(' '.repeat(5000) + '가' + '\u3000'.repeat(5000))

    expect(socket.sent).toEqual(['{"text":"가"}'])
  })

  it('should count a joined emoji as one character', async () => {
    const socket = await openMemberChat()
    const text = '👨‍👩‍👧‍👦' + '가'.repeat(199)

    submit(text)

    expect(socket.sent).toEqual([JSON.stringify({ text })])
  })

  function reject(socket: FakeWebSocket, text: string, code: 'RATE_LIMITED' | 'SLOW_MODE' = 'RATE_LIMITED') {
    socket.receive({ type: 'ERROR', code, message: '거절 이유', text, badge: null })
  }

  it.each(['RATE_LIMITED', 'SLOW_MODE'] as const)('should put the text back without resending it when %s rejects it', async (code) => {
    const socket = await openMemberChat()
    submit('다시 보낼 글')
    expect(input().value).toBe('')

    act(() => reject(socket, '다시 보낼 글', code))

    expect(input().value).toBe('다시 보낼 글')
    expect(socket.sent).toHaveLength(1)
    const list = screen.getByLabelText('채팅').querySelector('[aria-live]')!
    expect(Array.from(list.children, (row) => row.textContent)).toEqual(['거절 이유'])

    fireEvent.submit(input().closest('form')!)
    expect(socket.sent).toEqual(Array(2).fill('{"text":"다시 보낼 글"}'))
  })

  it('should keep what I am typing when an earlier message is rejected', async () => {
    const socket = await openMemberChat()
    submit('먼저 보낸 글')
    fireEvent.change(input(), { target: { value: '쓰는 중' } })

    act(() => reject(socket, '먼저 보낸 글'))

    expect(input().value).toBe('쓰는 중')
  })

  it('should put the text back when the input has only spaces', async () => {
    const socket = await openMemberChat()
    submit('보낸 글')
    fireEvent.change(input(), { target: { value: '  ' } })

    act(() => reject(socket, '보낸 글'))

    expect(input().value).toBe('보낸 글')
  })

  it('should keep the first rejected text when two messages are rejected together', async () => {
    const socket = await openMemberChat()
    submit('첫째')
    submit('둘째')

    act(() => {
      reject(socket, '첫째')
      reject(socket, '둘째')
    })

    expect(input().value).toBe('첫째')
  })

  it('should not put text rejected in the previous channel into the input of the next channel', async () => {
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER', profileImage: null })
    fetchFollowStatusMock.mockResolvedValue({ following: false, notifying: false })
    const client = new QueryClient()
    const panel = (channelId: number) => (
      <QueryClientProvider client={client}>
        <MemoryRouter>
          <ChatPanel channelId={channelId} live onClose={vi.fn()} key={channelId} />
        </MemoryRouter>
      </QueryClientProvider>
    )
    const { rerender } = render(panel(7))
    await screen.findByRole('textbox', { name: '채팅 입력' })
    submit('이전 채널 글')
    rerender(panel(8))

    act(() => reject(FakeWebSocket.instances[0]!, '이전 채널 글'))

    expect(input().value).toBe('')
  })
})

describe('ChatPanel login from another tab', () => {
  const me = { id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER', profileImage: null } as const
  const unauthenticated = new ApiError(401, { code: 'UNAUTHENTICATED', message: '로그인이 필요합니다' })
  const textbox = () => screen.findByRole('textbox', { name: '채팅 입력' })

  // 탭으로 돌아오면 회원을 다시 조회한다. 조회가 끝날 때까지 기다린다
  async function returnToTab(client: QueryClient) {
    const calls = fetchMeMock.mock.calls.length
    act(() => { window.dispatchEvent(new Event('visibilitychange')) })
    await waitFor(() => {
      expect(fetchMeMock.mock.calls.length).toBe(calls + 1)
      expect(client.isFetching()).toBe(0)
    })
  }

  async function openAs(member: 'guest' | 'member') {
    if (member === 'guest') fetchMeMock.mockRejectedValue(unauthenticated)
    else fetchMeMock.mockResolvedValue(me)
    fetchFollowStatusMock.mockResolvedValue({ following: false, notifying: false })
    const client = createQueryClient()
    renderPanel(true, client)
    if (member === 'guest') await screen.findByRole('button', { name: '후원하기' })
    else await textbox()
    const socket = FakeWebSocket.instances[0]!
    act(() => socket.open())
    return { client, socket }
  }

  it('should send through a new connection when a guest returns after logging in', async () => {
    const { client, socket } = await openAs('guest')
    const close = vi.spyOn(socket, 'close')
    fetchMeMock.mockResolvedValue(me)

    await returnToTab(client)

    expect(close).toHaveBeenCalledOnce()
    expect(FakeWebSocket.instances).toHaveLength(2)
    const next = FakeWebSocket.instances[1]!
    expect(next.url).toBe(socket.url)
    const input = await textbox()
    fireEvent.change(input, { target: { value: '안녕' } })
    fireEvent.submit(input.closest('form')!)
    expect([socket.sent, next.sent]).toEqual([[], ['{"text":"안녕"}']])
  })

  it('should show the input again when a member whose login ended returns after logging in', async () => {
    const { client, socket } = await openAs('member')
    fetchMeMock.mockRejectedValue(unauthenticated)
    act(() => socket.receive({ type: 'ERROR', code: 'LOGIN_REQUIRED', message: '로그인이 필요합니다', badge: null }))
    await waitFor(() => expect(client.isFetching()).toBe(0))
    await returnToTab(client)
    expect(FakeWebSocket.instances).toHaveLength(1)
    fetchMeMock.mockResolvedValue(me)

    await returnToTab(client)

    expect(FakeWebSocket.instances).toHaveLength(2)
    expect(await textbox()).not.toBeNull()
  })

  it('should show the input again when a member gets LOGIN_REQUIRED and returns once after logging in from another tab', async () => {
    const { client, socket } = await openAs('member')
    const calls = fetchMeMock.mock.calls.length
    act(() => socket.receive({ type: 'CHAT', id: '100-1', memberId: 32, nickname: '철수', text: '보던 글', badge: null }))
    fetchMeMock.mockRejectedValue(unauthenticated)
    act(() => socket.receive({ type: 'ERROR', code: 'LOGIN_REQUIRED', message: '로그인이 필요합니다', badge: null }))
    await waitFor(() => expect(client.getQueryState(['me'])?.status).toBe('error'))
    expect(fetchMeMock.mock.calls.length).toBe(calls + 1)
    expect(FakeWebSocket.instances).toHaveLength(1)
    fetchMeMock.mockResolvedValue(me)

    await returnToTab(client)

    expect(FakeWebSocket.instances).toHaveLength(2)
    expect(await textbox()).not.toBeNull()
    expect(screen.getByText('보던 글')).not.toBeNull()
  })

  const loginRequired = { type: 'ERROR', code: 'LOGIN_REQUIRED', message: '로그인이 필요합니다', badge: null } as const

  // 조회가 끝나고 그 결과가 화면과 연결에 반영될 때까지 기다린다
  async function settle(client: QueryClient) {
    await waitFor(() => expect(client.isFetching()).toBe(0))
    await act(async () => { await new Promise((resolve) => setTimeout(resolve, 50)) })
  }

  // 답을 나중에 주는 회원 조회
  function delayedLookup() {
    let answer!: () => void
    fetchMeMock.mockReturnValueOnce(new Promise((resolve) => { answer = () => resolve(me) }))
    return () => answer()
  }

  it('should look the member up once and open one more connection when LOGIN_REQUIRED arrives and the lookup succeeds', async () => {
    const { client, socket } = await openAs('member')
    const calls = fetchMeMock.mock.calls.length

    // 글 두 개를 이어 보내면 안내도 두 번 온다
    act(() => socket.receive(loginRequired))
    act(() => socket.receive(loginRequired))
    await settle(client)

    expect(fetchMeMock.mock.calls.length).toBe(calls + 1)
    expect(FakeWebSocket.instances).toHaveLength(2)
    expect(screen.queryByRole('textbox', { name: '채팅 입력' })).not.toBeNull()
  })

  it('should send through a new connection and keep the messages when LOGIN_REQUIRED arrives after the member logged in again', async () => {
    const { client, socket } = await openAs('member')
    act(() => socket.receive({ type: 'CHAT', id: '100-1', memberId: 32, nickname: '철수', text: '보던 글', badge: null }))
    await returnToTab(client)
    expect(FakeWebSocket.instances).toHaveLength(1)

    act(() => socket.receive(loginRequired))
    await settle(client)

    expect(FakeWebSocket.instances).toHaveLength(2)
    expect(screen.getByText('보던 글')).not.toBeNull()
    const input = await textbox()
    fireEvent.change(input, { target: { value: '안녕' } })
    fireEvent.submit(input.closest('form')!)
    expect([socket.sent, FakeWebSocket.instances[1]!.sent]).toEqual([[], ['{"text":"안녕"}']])
  })

  it('should stay read only when the lookup after LOGIN_REQUIRED fails for another reason until a later lookup succeeds', async () => {
    const { client, socket } = await openAs('member')
    fetchMeMock.mockRejectedValueOnce(new ApiError(503, null))

    act(() => socket.receive(loginRequired))
    await settle(client)

    expect(FakeWebSocket.instances).toHaveLength(1)
    expect(screen.getByRole('link', { name: '로그인하고 채팅에 참여하세요' })).not.toBeNull()

    await returnToTab(client)
    await settle(client)
    expect(FakeWebSocket.instances).toHaveLength(2)
    expect(await textbox()).not.toBeNull()
  })

  it('should open only one more connection when LOGIN_REQUIRED arrives after a 401 and the lookup succeeds', async () => {
    const { client, socket } = await openAs('member')
    fetchMeMock.mockRejectedValueOnce(unauthenticated)
    await returnToTab(client)
    expect(FakeWebSocket.instances).toHaveLength(1)

    act(() => socket.receive(loginRequired))
    await settle(client)

    expect(FakeWebSocket.instances).toHaveLength(2)
    expect(await textbox()).not.toBeNull()
  })

  it('should open only one more connection when the member returns to the tab during the lookup after LOGIN_REQUIRED', async () => {
    const { client, socket } = await openAs('member')
    const answer = delayedLookup()
    act(() => socket.receive(loginRequired))

    act(() => { window.dispatchEvent(new Event('visibilitychange')) })
    answer()
    await settle(client)

    expect(FakeWebSocket.instances).toHaveLength(2)
    expect(await textbox()).not.toBeNull()
  })

  it('should open only one more connection when LOGIN_REQUIRED arrives during the lookup for returning to the tab', async () => {
    const { client, socket } = await openAs('member')
    const answer = delayedLookup()
    act(() => { window.dispatchEvent(new Event('visibilitychange')) })

    act(() => socket.receive(loginRequired))
    answer()
    await settle(client)

    expect(FakeWebSocket.instances).toHaveLength(2)
    expect(await textbox()).not.toBeNull()
  })

  it('should keep the list without duplicates or hidden messages when the connection is replaced', async () => {
    const { client, socket } = await openAs('guest')
    const line = (id: string, memberId: number, text: string) => ({ type: 'CHAT' as const, id, memberId, nickname: '철수', text, badge: null })
    act(() => {
      socket.receive(line('100-1', 31, '가린 글'))
      socket.receive(line('100-2', 32, '보이는 글'))
      socket.receive({ type: 'HIDE', memberId: 31, id: '100-3' })
    })
    fetchMeMock.mockResolvedValue(me)
    await returnToTab(client)
    const texts = () => Array.from(screen.getByLabelText('채팅').querySelector('[aria-live]')!.children, (row) => row.textContent)
    expect(texts()).toEqual(['철수보이는 글'])

    act(() => FakeWebSocket.instances[1]!.receive({
      type: 'RECENT', messages: [line('100-1', 31, '가린 글'), line('100-2', 32, '보이는 글'), line('100-4', 32, '새 글')],
    }))

    expect(texts()).toEqual(['철수보이는 글', '철수새 글'])
  })

  it('should not show the reconnecting notice or retry when the replaced connection closes', async () => {
    const { client, socket } = await openAs('guest')
    fetchMeMock.mockResolvedValue(me)
    await returnToTab(client)
    vi.useFakeTimers()

    act(() => socket.disconnect())
    act(() => { vi.advanceTimersByTime(31_000) })

    expect(screen.queryByText('다시 연결하는 중…')).toBeNull()
    expect(FakeWebSocket.instances).toHaveLength(2)
  })

  it('should drop the pending retry when a guest returns after logging in while disconnected', async () => {
    const { client, socket } = await openAs('guest')
    vi.useFakeTimers({ shouldAdvanceTime: true })
    vi.spyOn(Math, 'random').mockReturnValue(0.999)
    act(() => socket.disconnect())
    fetchMeMock.mockResolvedValue(me)
    await returnToTab(client)
    expect(FakeWebSocket.instances).toHaveLength(2)
    act(() => FakeWebSocket.instances[1]!.open())

    act(() => { vi.advanceTimersByTime(31_000) })

    expect(FakeWebSocket.instances).toHaveLength(2)
    expect(screen.queryByText('다시 연결하는 중…')).toBeNull()
  })

  it('should keep one connection when a guest returns without logging in', async () => {
    const { client } = await openAs('guest')

    await returnToTab(client)
    await returnToTab(client)

    expect(FakeWebSocket.instances).toHaveLength(1)
  })

  it('should keep one connection when a member opens the page and returns to the tab', async () => {
    const { client } = await openAs('member')
    expect(FakeWebSocket.instances).toHaveLength(1)

    await returnToTab(client)

    expect(FakeWebSocket.instances).toHaveLength(1)
  })

  it('should keep one connection when the first member lookup fails for another reason before succeeding', async () => {
    fetchMeMock.mockRejectedValue(new ApiError(503, null))
    fetchFollowStatusMock.mockResolvedValue({ following: false, notifying: false })
    const client = createQueryClient()
    renderPanel(true, client)
    await screen.findByRole('button', { name: '후원하기' })
    fetchMeMock.mockResolvedValue(me)

    await returnToTab(client)

    expect(await textbox()).not.toBeNull()
    expect(FakeWebSocket.instances).toHaveLength(1)
  })
})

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
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER', profileImage: null })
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
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER', profileImage: null })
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
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER', profileImage: null })
    renderPanel()
    await screen.findByRole('textbox', { name: '채팅 입력' })
    const socket = FakeWebSocket.instances[0]!
    act(() => socket.receive({ type: 'ERROR', code: 'LOGIN_REQUIRED', message: '로그인이 필요합니다', badge: null }))

    expect(screen.queryByRole('textbox', { name: '채팅 입력' })).toBeNull()
    expect(screen.getByRole('link', { name: '로그인하고 채팅에 참여하세요' })).not.toBeNull()
  })

  it('should open the donation popup from 후원하기 when a member watches a live channel', async () => {
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER', profileImage: null })
    fetchFollowStatusMock.mockResolvedValue({ following: false, notifying: false })
    renderPanel()

    fireEvent.click(await screen.findByRole('button', { name: '후원하기' }))

    expect(screen.getByRole('dialog', { name: '후원 팝업' })).not.toBeNull()
  })

  it('should open the donation popup outside the chat form so the popup form is not nested', async () => {
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER', profileImage: null })
    fetchFollowStatusMock.mockResolvedValue({ following: false, notifying: false })
    renderPanel()

    fireEvent.click(await screen.findByRole('button', { name: '후원하기' }))

    expect(screen.getByRole('dialog', { name: '후원 팝업' }).closest('form')).toBeNull()
  })

  it('should send the typed message when a member clicks 채팅', async () => {
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER', profileImage: null })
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
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER', profileImage: null })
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
    fetchMeMock.mockRejectedValue(new ApiError(401, null))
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
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER', profileImage: null })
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
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'MEMBER', profileImage: null })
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

  // 회원 7이 채널을 보는 중. ownChannel이면 팔로우 여부 조회가 내 채널이라고(400) 답한다
  async function watchAsMember(ownChannel: boolean) {
    fetchMeMock.mockResolvedValue({ id: 7, email: 'member@example.com', nickname: '하늘', role: 'STREAMER', profileImage: null })
    if (ownChannel) {
      fetchFollowStatusMock.mockRejectedValue(new ApiError(400, {
        code: 'CANNOT_FOLLOW_OWN_CHANNEL', message: '내 채널은 팔로우할 수 없습니다',
      }))
    } else {
      fetchFollowStatusMock.mockResolvedValue({ following: false, notifying: false })
    }
    renderPanel()
    await screen.findByRole('textbox', { name: '채팅 입력' })
    const socket = FakeWebSocket.instances[0]!
    act(() => {
      socket.receive({ type: 'CHAT', memberId: 7, nickname: '하늘', text: '내 채팅', badge: 'STREAMER', sentAt: 1 })
      socket.receive({ type: 'CHAT', memberId: 31, nickname: '철수', text: '철수 채팅', badge: null, sentAt: 2 })
      socket.receive({ type: 'DONATION', memberId: 32, nickname: '민수', amount: 1000, text: '민수 후원', badge: null, sentAt: 3 })
    })
    return socket
  }

  it('should open the chat section of studio settings for the channel owner', async () => {
    await watchAsMember(true)
    fireEvent.click(await screen.findByRole('button', { name: '채팅 설정' }))
    expect(await screen.findByText('#chat-settings')).toBeTruthy()
  })

  it('should hide chat settings when watching another channel', async () => {
    await watchAsMember(false)
    expect(screen.queryByRole('button', { name: '채팅 설정' })).toBeNull()
  })

  async function expectDialogFor(memberId: number, nickname: string) {
    const dialog = within(screen.getByRole('dialog', { name: '활동 제한' }))
    expect(dialog.getByText(nickname)).toBeTruthy()
    fireEvent.click(dialog.getByRole('button', { name: '제한' }))
    await waitFor(() => expect(vi.mocked(restrictMember).mock.lastCall?.[0]).toMatchObject({ memberId }))
  }

  it('should open the restriction dialog when a chat nickname is clicked in my channel', async () => {
    await watchAsMember(true)

    fireEvent.click(await screen.findByRole('button', { name: '철수' }))

    await expectDialogFor(31, '철수')
  })

  it('should open the restriction dialog when a donation nickname is clicked in my channel', async () => {
    await watchAsMember(true)

    fireEvent.click(await screen.findByRole('button', { name: '민수' }))

    await expectDialogFor(32, '민수')
  })

  it("should make only other members' nicknames clickable when my own message is in the list", async () => {
    await watchAsMember(true)

    expect(await screen.findByRole('button', { name: '철수' })).toBeTruthy()
    expect(screen.getByText('하늘')).toBeTruthy()
    expect(screen.queryByRole('button', { name: '하늘' })).toBeNull()
  })

  it('should never show the member id when chats and donations carry it', async () => {
    const socket = await watchAsMember(true)
    act(() => {
      socket.receive({ type: 'CHAT', memberId: 987654, nickname: '별이', text: '별이 채팅', badge: null, sentAt: 4 })
      socket.receive({ type: 'DONATION', memberId: 987654, nickname: '별이', amount: 500, text: '별이 후원', badge: null, sentAt: 5 })
    })

    expect(screen.getByText('별이 채팅')).toBeTruthy()
    expect(screen.getByText('별이 후원')).toBeTruthy()
    expect(document.body.innerHTML).not.toContain('987654')
  })

  it('should not make nicknames clickable when the channel belongs to someone else', async () => {
    await watchAsMember(false)
    // 팔로우 여부 조회가 끝나야 나온다
    await screen.findByRole('button', { name: '후원하기' })

    expect(screen.getByText('철수')).toBeTruthy()
    expect(screen.queryByRole('button', { name: '철수' })).toBeNull()
    expect(screen.queryByRole('button', { name: '민수' })).toBeNull()
  })

  it('should not make nicknames clickable when the visitor is not logged in', async () => {
    const unauthenticated = new ApiError(401, { code: 'UNAUTHENTICATED', message: '로그인이 필요합니다' })
    fetchMeMock.mockRejectedValue(unauthenticated)
    fetchFollowStatusMock.mockRejectedValue(unauthenticated)
    renderPanel()
    await screen.findByRole('button', { name: '후원하기' })

    act(() => FakeWebSocket.instances[0]!.receive({
      type: 'CHAT', memberId: 31, nickname: '철수', text: '철수 채팅', badge: null, sentAt: 1,
    }))

    expect(screen.getByText('철수')).toBeTruthy()
    expect(screen.queryByRole('button', { name: '철수' })).toBeNull()
  })

  it('should stop nicknames being clickable when LOGIN_REQUIRED arrives in my channel', async () => {
    const socket = await watchAsMember(true)
    await screen.findByRole('button', { name: '철수' })

    act(() => socket.receive({ type: 'ERROR', code: 'LOGIN_REQUIRED', message: '로그인이 필요합니다', badge: null }))

    expect(screen.getByText('철수')).toBeTruthy()
    expect(screen.queryByRole('button', { name: '철수' })).toBeNull()
  })
})
describe('ChatPanel recent messages', () => {
  it('should show the last fifty mixed messages followed by live chat when a guest opens the channel', async () => {
    fetchMeMock.mockRejectedValue(new ApiError(401, { code: 'UNAUTHENTICATED', message: '로그인이 필요합니다' }))
    renderPanel()
    const socket = FakeWebSocket.instances[0]!
    expect(socket.url).toContain('recent=true')
    const messages = Array.from({ length: 50 }, (_, i) => ({
      type: i % 2 ? 'DONATION' : 'CHAT', amount: 1000, memberId: 31,
      nickname: '하늘', text: `글-${i + 11}`, badge: null, id: `100-${i}`,
    }))
    act(() => {
      socket.receive({ type: 'RECENT', messages })
      socket.receive({ type: 'CHAT', nickname: '별이', text: '새 글', badge: null, id: '101-0' } as ChatMessage)
    })
    const log = screen.getByLabelText('채팅').querySelector('[aria-live="polite"]')!
    expect(Array.from(log.children, row => row.textContent?.match(/글-\d+|새 글/)?.[0]))
      .toEqual([...messages.map(item => item.text), '새 글'])
    expect(log.children[1]?.textContent).toContain('1,000')
  })
})
