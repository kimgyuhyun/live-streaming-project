import { act, cleanup, renderHook } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { useChat, type ChatMessage } from './useChat.ts'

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

  receive(message: ChatMessage) {
    for (const listener of this.listeners.get('message') ?? []) {
      listener({ data: JSON.stringify(message) })
    }
  }
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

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
})
