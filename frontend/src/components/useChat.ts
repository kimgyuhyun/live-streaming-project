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
  reconnecting: boolean
} {
  const [messages, setMessages] = useState<ChatMessage[]>([])
  const [loginRequired, setLoginRequired] = useState(false)
  const [reconnecting, setReconnecting] = useState(false)
  const socketRef = useRef<WebSocket | null>(null)

  useEffect(() => {
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    const url = protocol + '//' + window.location.host + '/ws/chat?channelId=' + channelId
    let retryDelay = 1000
    let retryTimer: number | undefined

    function connect() {
      const socket = new WebSocket(url)
      socketRef.current = socket

      socket.addEventListener('open', () => {
        if (socketRef.current !== socket) return
        retryDelay = 1000
        setReconnecting(false)
      })

      socket.addEventListener('close', () => {
        if (socketRef.current !== socket) return
        socketRef.current = null
        setReconnecting(true)
        retryTimer = window.setTimeout(connect, retryDelay + Math.random() * 1000)
        retryDelay = Math.min(retryDelay * 2, 30_000)
      })

      socket.addEventListener('message', (event) => {
        if (socketRef.current !== socket) return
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
    }

    connect()
    return () => {
      window.clearTimeout(retryTimer)
      const socket = socketRef.current
      socketRef.current = null
      socket?.close()
      setReconnecting(false)
    }
  }, [channelId])

  const send = useCallback((text: string) => {
    const socket = socketRef.current
    if (socket?.readyState === WebSocket.OPEN) {
      socket.send(JSON.stringify({ text }))
    }
  }, [])

  return { messages, send, loginRequired, reconnecting }
}
