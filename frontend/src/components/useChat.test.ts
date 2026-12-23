import { act, cleanup, renderHook } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { useChat, type ChatDonationMessage, type ChatHide, type ChatMessage } from './useChat.ts'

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

  receive(message: ChatMessage | ChatDonationMessage | ChatHide) {
    for (const listener of this.listeners.get('message') ?? []) {
      listener({ data: JSON.stringify(message) })
    }
  }
}

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

function advanceTimers(ms: number) {
  act(() => { vi.advanceTimersByTime(ms) })
}

function mockReconnectTimers() {
  vi.stubGlobal('WebSocket', FakeWebSocket)
  FakeWebSocket.instances.length = 0
  vi.useFakeTimers()
  return vi.spyOn(Math, 'random')
}

describe('useChat', () => {
  it('should keep only the latest 200 received chat messages when more than 200 messages arrive', () => {
    vi.stubGlobal('WebSocket', FakeWebSocket)
    FakeWebSocket.instances.length = 0
    const { result } = renderHook(() => useChat(7))
    const socket = FakeWebSocket.instances[0]
    expect(socket).not.toBeUndefined()

    act(() => {
      for (let i = 0; i < 205; i++) {
        socket!.receive({ type: 'CHAT', nickname: '하늘', text: String(i), badge: null, sentAt: i })
      }
    })

    expect(result.current.messages).toHaveLength(200)
    expect(result.current.messages[0]?.text).toBe('5')
    expect(result.current.messages[199]?.text).toBe('204')
  })

  it('should make the first retry after one second plus the chosen jitter when a socket closes', () => {
    const random = mockReconnectTimers()
    for (const [jitter, delay] of [[0, 1000], [0.999, 1999]] as const) {
      random.mockReturnValue(jitter)
      const { unmount } = renderHook(() => useChat(7))
      const countBeforeRetry = FakeWebSocket.instances.length
      act(() => FakeWebSocket.instances.at(-1)!.disconnect())

      advanceTimers(delay - 1)
      expect(FakeWebSocket.instances).toHaveLength(countBeforeRetry)
      advanceTimers(1)
      expect(FakeWebSocket.instances).toHaveLength(countBeforeRetry + 1)
      unmount()
    }
  })

  it('should double failed retry delays up to a thirty second base and add fresh jitter each time', () => {
    const delays = [1000, 2250, 4500, 8750, 16000, 30125, 30375]
    const random = mockReconnectTimers()
    for (const jitter of [0, 0.25, 0.5, 0.75, 0, 0.125, 0.375]) {
      random.mockReturnValueOnce(jitter)
    }
    renderHook(() => useChat(7))

    for (const [attempt, delay] of delays.entries()) {
      act(() => FakeWebSocket.instances[attempt]!.disconnect())
      advanceTimers(delay - 1)
      expect(FakeWebSocket.instances).toHaveLength(attempt + 1)
      advanceTimers(1)
      expect(FakeWebSocket.instances).toHaveLength(attempt + 2)
    }
  })

  it('should restart at the first retry delay when a reconnected socket closes', () => {
    mockReconnectTimers().mockReturnValue(0.25)
    renderHook(() => useChat(7))
    act(() => FakeWebSocket.instances[0]!.disconnect())
    advanceTimers(1250)
    expect(FakeWebSocket.instances).toHaveLength(2)
    act(() => FakeWebSocket.instances[1]!.disconnect())
    advanceTimers(2250)
    expect(FakeWebSocket.instances).toHaveLength(3)

    const connected = FakeWebSocket.instances[2]!
    act(() => connected.open())
    act(() => connected.disconnect())
    advanceTimers(1249)
    expect(FakeWebSocket.instances).toHaveLength(3)
    advanceTimers(1)
    expect(FakeWebSocket.instances).toHaveLength(4)
  })

  it('should cancel a pending retry when the channel changes or the hook unmounts', () => {
    mockReconnectTimers().mockReturnValue(0)
    const { rerender, unmount } = renderHook((channelId) => useChat(channelId), { initialProps: 7 })
    act(() => FakeWebSocket.instances[0]!.disconnect())
    advanceTimers(1000)
    expect(FakeWebSocket.instances).toHaveLength(2)

    act(() => FakeWebSocket.instances[1]!.disconnect())
    rerender(8)
    expect(FakeWebSocket.instances[2]?.url).toContain('channelId=8')
    advanceTimers(31_000)
    expect(FakeWebSocket.instances).toHaveLength(3)

    act(() => FakeWebSocket.instances[2]!.disconnect())
    unmount()
    advanceTimers(31_000)
    expect(FakeWebSocket.instances).toHaveLength(3)
  })

  function openRoom() {
    vi.stubGlobal('WebSocket', FakeWebSocket)
    FakeWebSocket.instances.length = 0
    const { result } = renderHook(() => useChat(7))
    const socket = FakeWebSocket.instances[0]!
    const texts = () => result.current.messages.map((message) => message.text)
    return { result, socket, texts }
  }

  it("should remove only that member's chats and donations when HIDE arrives", () => {
    const { result, socket, texts } = openRoom()
    act(() => {
      socket.receive({ type: 'CHAT', memberId: 31, nickname: '철수', text: '이전 이름', badge: null })
      socket.receive({ type: 'CHAT', memberId: 32, nickname: '민수', text: '민수 채팅', badge: null })
      socket.receive({ type: 'CHAT', memberId: 31, nickname: '영희', text: '새 이름', badge: null })
      socket.receive({ type: 'DONATION', memberId: 31, nickname: '영희', amount: 1000, text: '영희 후원', badge: null })
      socket.receive({ type: 'DONATION', memberId: 32, nickname: '민수', amount: 500, text: '민수 후원', badge: null })
    })
    expect(texts()).toHaveLength(5)

    act(() => socket.receive({ type: 'HIDE', memberId: 31 }))

    expect(texts()).toEqual(['민수 채팅', '민수 후원'])
    expect(result.current.hides).toEqual([{ type: 'HIDE', memberId: 31 }])
  })

  it('should keep new chats and donations from the same member when they arrive after HIDE', () => {
    const { socket, texts } = openRoom()
    act(() => {
      socket.receive({ type: 'CHAT', memberId: 31, nickname: '철수', text: '지난 글', badge: null })
      socket.receive({ type: 'HIDE', memberId: 31 })
      socket.receive({ type: 'CHAT', memberId: 31, nickname: '철수', text: '풀린 뒤 채팅', badge: null })
    })

    act(() => socket.receive({
      type: 'DONATION', memberId: 31, nickname: '철수', amount: 1000, text: '풀린 뒤 후원', badge: null,
    }))

    expect(texts()).toEqual(['풀린 뒤 채팅', '풀린 뒤 후원'])
  })
})
