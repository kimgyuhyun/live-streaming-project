import { useCallback, useEffect, useRef, useState } from 'react'

export interface ChatMessage {
  type: 'CHAT' | 'ERROR'
  nickname?: string
  text?: string
  badge: 'STREAMER' | 'BOT' | null
  sentAt?: number
  code?: 'LOGIN_REQUIRED' | 'INVALID_MESSAGE' | 'RATE_LIMITED'
  message?: string
}

export function useChat(channelId: number): {
  messages: ChatMessage[]
  send(text: string): void
  loginRequired: boolean
} {
  const [messages, setMessages] = useState<ChatMessage[]>([])
  const [loginRequired, setLoginRequired] = useState(false)
  const socketRef = useRef<WebSocket | null>(null)

  useEffect(() => {
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    const socket = new WebSocket(protocol + '//' + window.location.host + '/ws/chat?channelId=' + channelId)
    socketRef.current = socket

    socket.addEventListener('message', (event) => {
      try {
        const received = JSON.parse(event.data as string) as ChatMessage
        if (received.type !== 'CHAT' && received.type !== 'ERROR') return
        if (received.type === 'ERROR' && received.code === 'LOGIN_REQUIRED') {
          setLoginRequired(true)
        }

        const message: ChatMessage = received.type === 'CHAT'
          ? {
              type: 'CHAT',
              nickname: received.nickname,
              text: received.text,
              badge: received.badge === 'STREAMER' || received.badge === 'BOT' ? received.badge : null,
              sentAt: received.sentAt,
            }
          : {
              type: 'ERROR',
              code: received.code,
              message: received.message,
              badge: null,
            }
        setMessages((current) => [...current, message].slice(-200))
      } catch {
        // Ignore malformed server frames.
      }
    })

    return () => {
      socket.close()
      socketRef.current = null
    }
  }, [channelId])

  const send = useCallback((text: string) => {
    const socket = socketRef.current
    if (socket?.readyState === WebSocket.OPEN) {
      socket.send(JSON.stringify({ text }))
    }
  }, [])

  return { messages, send, loginRequired }
}
