import { useCallback, useEffect, useRef, useState } from 'react'

const INITIAL_RETRY_DELAY_MS = 1000
const MAX_RETRY_DELAY_MS = 30_000
const RETRY_JITTER_MS = 1000
// 서버는 연결을 받은 뒤 채팅방 구독에 실패하면 바로 끊는다. 열린 것만으로는 다시 붙었다고 보지 않는다
const STABLE_CONNECTION_MS = 5000

export interface ChatMessage {
  type: 'CHAT' | 'ERROR'
  id?: string
  localKey?: number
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
  id?: string
  localKey?: number
  memberId?: number
  nickname: string
  amount: number
  text?: string
  badge: null
  sentAt?: number
}

export interface ChatHide {
  type: 'HIDE'
  memberId: number
  id?: string
}

type Message = ChatMessage | ChatDonationMessage
type Frame = Message | ChatHide | { type: 'RECENT'; messages: Message[] }

function compareIds(left: string, right: string) {
  const [leftTime, leftSequence] = left.split('-').map(Number)
  const [rightTime, rightSequence] = right.split('-').map(Number)
  return leftTime! - rightTime! || leftSequence! - rightSequence!
}

// id가 없는 글을 화면 목록에서 구분하는 번호. 받은 순서대로 붙인다
let nextLocalKey = 0

function normalizeMessage(received: Message): Message | undefined {
  const id = received.id && /^\d+-\d+$/.test(received.id) ? received.id : undefined
  const localKey = id ? undefined : nextLocalKey++
  if (received.type === 'CHAT') {
    return {
      type: 'CHAT', id, localKey, memberId: received.memberId, nickname: received.nickname, text: received.text,
      badge: received.badge === 'STREAMER' ? received.badge : null, sentAt: received.sentAt,
    }
  }
  if (received.type === 'DONATION' && typeof received.nickname === 'string' && Number.isSafeInteger(received.amount)) {
    return {
      type: 'DONATION', id, localKey, memberId: received.memberId, nickname: received.nickname, amount: received.amount,
      text: typeof received.text === 'string' ? received.text : undefined, badge: null, sentAt: received.sentAt,
    }
  }
  if (received.type === 'ERROR') {
    return { type: 'ERROR', localKey, code: received.code, message: received.message, badge: null }
  }
}

function mergeMessages(current: Message[], incoming: Message[], hiddenBefore: Map<number, string>) {
  const merged = [...current]
  const ids = new Set(current.map(item => item.id))
  for (const message of incoming) {
    const id = message.id
    if (!id) {
      merged.push(message)
      continue
    }
    const cutoff = message.memberId === undefined ? undefined : hiddenBefore.get(message.memberId)
    if (ids.has(id) || (cutoff && compareIds(id, cutoff) < 0)) continue
    ids.add(id)
    // 번호 없는 안내는 바로 앞 메시지 뒤에 둔다.
    const index = merged.findIndex(item => item.id && compareIds(item.id, id) > 0)
    if (index < 0) merged.push(message)
    else merged.splice(index, 0, message)
  }
  return merged.slice(-200)
}

export function useChat(channelId: number, recent = false): {
  messages: (ChatMessage | ChatDonationMessage)[]
  // 받은 순서대로 최근 200개. messages에는 이미 적용돼 있고, 따로 대기열을 둔 오버레이가 쓴다
  hides: ChatHide[]
  // 보냈으면 true. 연결이 열려 있지 않으면 보내지 않고 false
  send(text: string): boolean
  // 서버가 거절하며 돌려준 글을 받는다. 받은 순서대로 부른다. 돌려주는 함수를 부르면 그만 받는다
  onRejected(listener: (text: string) => void): () => void
  // 지금 로그인으로 연결을 새로 열고 loginRequired를 푼다. 받은 글과 가린 글은 그대로다
  reopen(): void
  loginRequired: boolean
  reconnecting: boolean
} {
  const [messages, setMessages] = useState<(ChatMessage | ChatDonationMessage)[]>([])
  const [hides, setHides] = useState<ChatHide[]>([])
  const [loginRequired, setLoginRequired] = useState(false)
  const [reconnecting, setReconnecting] = useState(false)
  const socketRef = useRef<WebSocket | null>(null)
  const reconnectNowRef = useRef<(() => void) | null>(null)
  const rejectedListenerRef = useRef<((text: string) => void) | null>(null)

  useEffect(() => {
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    const url = protocol + '//' + window.location.host + '/ws/chat?channelId=' + channelId + (recent ? '&recent=true' : '')
    const hiddenBefore = new Map<number, string>()
    let retryDelay = INITIAL_RETRY_DELAY_MS
    let retryTimer: number | undefined
    let stableTimer: number | undefined

    function connect() {
      const socket = new WebSocket(url)
      socketRef.current = socket

      socket.addEventListener('open', () => {
        if (socketRef.current !== socket) return
        stableTimer = window.setTimeout(() => { retryDelay = INITIAL_RETRY_DELAY_MS }, STABLE_CONNECTION_MS)
        setReconnecting(false)
      })

      socket.addEventListener('close', () => {
        if (socketRef.current !== socket) return
        socketRef.current = null
        window.clearTimeout(stableTimer)
        setReconnecting(true)
        retryTimer = window.setTimeout(connect, retryDelay + Math.random() * RETRY_JITTER_MS)
        retryDelay = Math.min(retryDelay * 2, MAX_RETRY_DELAY_MS)
      })

      socket.addEventListener('message', (event) => {
        if (socketRef.current !== socket) return
        try {
          const received = JSON.parse(event.data as string) as Frame
          if (received.type === 'HIDE') {
            if (!Number.isSafeInteger(received.memberId)) return
            const hide: ChatHide = { type: 'HIDE', memberId: received.memberId }
            const id = received.id
            if (id && /^\d+-\d+$/.test(id)) {
              hide.id = id
              const previous = hiddenBefore.get(hide.memberId)
              if (!previous || compareIds(id, previous) > 0) hiddenBefore.set(hide.memberId, id)
            }
            setMessages(current => current.filter(item =>
              item.memberId !== hide.memberId || (item.id && hide.id && compareIds(item.id, hide.id) > 0)))
            setHides(current => [...current, hide].slice(-200))
            return
          }
          if (received.type === 'ERROR' && received.code === 'LOGIN_REQUIRED') setLoginRequired(true)
          if (received.type === 'ERROR' && typeof received.text === 'string') rejectedListenerRef.current?.(received.text)
          const incoming = received.type === 'RECENT' ? received.messages : [received]
          const messages = incoming.map(normalizeMessage).filter(item => item !== undefined)
          setMessages(current => mergeMessages(current, messages, hiddenBefore))
        } catch {
          // Ignore malformed server frames.
        }
      })
    }

    function disconnect() {
      window.clearTimeout(retryTimer)
      window.clearTimeout(stableTimer)
      const socket = socketRef.current
      socketRef.current = null
      socket?.close()
    }

    connect()
    reconnectNowRef.current = () => {
      disconnect()
      connect()
    }
    return () => {
      reconnectNowRef.current = null
      disconnect()
      setReconnecting(false)
    }
  }, [channelId, recent])

  const send = useCallback((text: string) => {
    const socket = socketRef.current
    if (socket?.readyState !== WebSocket.OPEN) return false
    socket.send(JSON.stringify({ text }))
    return true
  }, [])

  const onRejected = useCallback((listener: (text: string) => void) => {
    rejectedListenerRef.current = listener
    return () => { rejectedListenerRef.current = null }
  }, [])

  const reopen = useCallback(() => {
    setLoginRequired(false)
    reconnectNowRef.current?.()
  }, [])

  return { messages, hides, send, onRejected, reopen, loginRequired, reconnecting }
}
