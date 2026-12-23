import { useCallback, useEffect, useRef, useState } from 'react'

const INITIAL_RETRY_DELAY_MS = 1000
const MAX_RETRY_DELAY_MS = 30_000
const RETRY_JITTER_MS = 1000

export interface ChatMessage {
  type: 'CHAT' | 'ERROR'
  memberId?: number
  nickname?: string
  text?: string
  badge: 'STREAMER' | null
  sentAt?: number
  code?: 'LOGIN_REQUIRED' | 'INVALID_MESSAGE' | 'RATE_LIMITED' | 'RESTRICTED' | 'FOLLOWERS_ONLY' | 'BANNED_WORD' | 'SLOW_MODE' | 'CHECK_FAILED'
  message?: string
}

export interface ChatDonationMessage {
  type: 'DONATION'
  memberId?: number
  nickname: string
  amount: number
  text?: string
  badge: null
  sentAt?: number
}

// 활동을 제한한 회원의 지난 글을 지우라는 사건. 받기 전에 온 글에만 적용한다.
// 제한이 풀린 뒤에 온 글까지 가리지 않도록 회원 번호를 기억해 두고 거르지 않는다
export interface ChatHide {
  type: 'HIDE'
  memberId: number
}

export function useChat(channelId: number): {
  messages: (ChatMessage | ChatDonationMessage)[]
  // 받은 순서대로 최근 200개. messages에는 이미 적용돼 있고, 따로 대기열을 둔 오버레이가 쓴다
  hides: ChatHide[]
  send(text: string): void
  loginRequired: boolean
  reconnecting: boolean
} {
  const [messages, setMessages] = useState<(ChatMessage | ChatDonationMessage)[]>([])
  const [hides, setHides] = useState<ChatHide[]>([])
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
          const received = JSON.parse(event.data as string) as ChatMessage | ChatDonationMessage | ChatHide
          if (received.type === 'HIDE') {
            if (!Number.isSafeInteger(received.memberId)) return
            const hide: ChatHide = { type: 'HIDE', memberId: received.memberId }
            setMessages((current) => current.filter((item) => item.memberId !== hide.memberId))
            setHides((current) => [...current, hide].slice(-200))
            return
          }
          let message: ChatMessage | ChatDonationMessage
          if (received.type === 'CHAT') {
            message = {
              type: 'CHAT',
              memberId: received.memberId,
              nickname: received.nickname,
              text: received.text,
              badge: received.badge === 'STREAMER' ? received.badge : null,
              sentAt: received.sentAt,
            }
          } else if (received.type === 'DONATION') {
            if (typeof received.nickname !== 'string' || !Number.isSafeInteger(received.amount)) return
            message = {
              type: 'DONATION',
              memberId: received.memberId,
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

  return { messages, hides, send, loginRequired, reconnecting }
}
