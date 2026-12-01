import { useCallback, useEffect, useRef, useState } from 'react'

const INITIAL_RETRY_DELAY_MS = 1000
const MAX_RETRY_DELAY_MS = 30_000
const RETRY_JITTER_MS = 1000

export interface ChatMessage {
  type: 'CHAT' | 'ERROR'
  nickname?: string
  text?: string
  badge: 'STREAMER' | 'BOT' | null
  sentAt?: number
  code?: 'LOGIN_REQUIRED' | 'INVALID_MESSAGE' | 'RATE_LIMITED'
  message?: string
}

export interface ChatDonationMessage {
  type: 'DONATION'
  nickname: string
  amount: number
  text?: string
  badge: null
  sentAt?: number
}

export function useChat(channelId: number): {
  messages: (ChatMessage | ChatDonationMessage)[]
  send(text: string): void
  loginRequired: boolean
  reconnecting: boolean
} {
  const [messages, setMessages] = useState<(ChatMessage | ChatDonationMessage)[]>([])
  const [loginRequired, setLoginRequired] = useState(false)
  const [reconnecting, setReconnecting] = useState(false)
  const socketRef = useRef<WebSocket | null>(null)

  useEffect(() => {
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    const url = protocol + '//' + window.location.host + '/ws/chat?channelId=' + channelId
    let retryDelay = INITIAL_RETRY_DELAY_MS
    let retryTimer: number | undefined

    function connect() {
      const socket = new WebSocket(url)
      socketRef.current = socket

      socket.addEventListener('open', () => {
        if (socketRef.current !== socket) return
        retryDelay = INITIAL_RETRY_DELAY_MS
        setReconnecting(false)
      })

      socket.addEventListener('close', () => {
        if (socketRef.current !== socket) return
        socketRef.current = null
        setReconnecting(true)
        retryTimer = window.setTimeout(connect, retryDelay + Math.random() * RETRY_JITTER_MS)
        retryDelay = Math.min(retryDelay * 2, MAX_RETRY_DELAY_MS)
      })

      socket.addEventListener('message', (event) => {
        if (socketRef.current !== socket) return
        try {
          const received = JSON.parse(event.data as string) as ChatMessage | ChatDonationMessage
          let message: ChatMessage | ChatDonationMessage
          if (received.type === 'CHAT') {
            message = {
              type: 'CHAT',
              nickname: received.nickname,
              text: received.text,
              badge: received.badge === 'STREAMER' || received.badge === 'BOT' ? received.badge : null,
              sentAt: received.sentAt,
            }
          } else if (received.type === 'DONATION') {
            if (typeof received.nickname !== 'string' || !Number.isSafeInteger(received.amount)) return
            message = {
              type: 'DONATION',
              nickname: received.nickname,
              amount: received.amount,
              text: typeof received.text === 'string' ? received.text : undefined,
              badge: null,
              sentAt: received.sentAt,
            }
          } else if (received.type === 'ERROR') {
            if (received.code === 'LOGIN_REQUIRED') setLoginRequired(true)
            message = { type: 'ERROR', code: received.code, message: received.message, badge: null }
          } else {
            return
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
