import { useEffect, useEffectEvent } from 'react'
import { ApiError } from '../api/client.ts'
import type { NewNotification } from '../api/notifications.ts'

// useChat.ts와 같은 간격. 무작위로 더하는 시간까지 합쳐 최대 간격을 넘지 않는다
const INITIAL_RETRY_DELAY_MS = 1000
const MAX_RETRY_DELAY_MS = 30_000
const RETRY_JITTER_MS = 1000

interface Handlers {
  onNotification(item: NewNotification): void
  // 안 읽은 것을 읽지 못하면 실패한다. 로그인이 풀렸으면 401(ApiError)
  readUnread(): Promise<void>
}

// 보고 있는 탭에서만 알림 연결을 열어 둔다(PRD viewer V8)
export function useNotificationStream(handlers: Handlers): void {
  const onNotification = useEffectEvent(handlers.onNotification)
  const readUnread = useEffectEvent(handlers.readUnread)

  useEffect(() => {
    let source: EventSource | null = null
    let retryTimer: number | undefined
    let retryDelay = INITIAL_RETRY_DELAY_MS

    function disconnect() {
      window.clearTimeout(retryTimer)
      source?.close()
      source = null
    }

    function connect() {
      const opened = new EventSource('/api/me/notifications/stream')
      source = opened
      opened.addEventListener('open', () => {
        if (source !== opened) return
        retryDelay = INITIAL_RETRY_DELAY_MS
        // 연결이 없던 동안 온 알림까지 맞춘다. 브라우저가 스스로 다시 붙었을 때도 같다
        readUnread().catch((failure: unknown) => {
          if (source !== opened) return
          disconnect()
          // 연결을 그대로 두면 다음에 열릴 때까지 숫자가 틀린 채로 남는다
          if (!isSignedOut(failure)) scheduleRetry()
        })
      })
      opened.addEventListener('notification', (event) => {
        if (source === opened) onNotification(JSON.parse(event.data) as NewNotification)
      })
      opened.addEventListener('error', () => {
        // 끊기기만 했으면 브라우저가 다시 붙는다. 오류 응답을 받으면 브라우저가 멈추므로 직접 다시 연다
        if (source !== opened || opened.readyState !== EventSource.CLOSED) return
        source = null
        scheduleRetry()
      })
    }

    function scheduleRetry() {
      const delay = Math.min(retryDelay + Math.random() * RETRY_JITTER_MS, MAX_RETRY_DELAY_MS)
      retryDelay = Math.min(retryDelay * 2, MAX_RETRY_DELAY_MS)
      const timer = window.setTimeout(async () => {
        // EventSource는 상태 코드를 알려 주지 않는다. 먼저 읽어 보고 로그인이 풀렸는지 가른다
        const failure = await readUnread().then(() => null, (reason: unknown) => reason)
        if (retryTimer !== timer) return
        if (failure === null) connect()
        else if (!isSignedOut(failure)) scheduleRetry()
      }, delay)
      retryTimer = timer
    }

    function followVisibility() {
      disconnect()
      retryTimer = undefined
      retryDelay = INITIAL_RETRY_DELAY_MS
      if (document.visibilityState === 'visible') connect()
    }

    followVisibility()
    document.addEventListener('visibilitychange', followVisibility)
    return () => {
      document.removeEventListener('visibilitychange', followVisibility)
      disconnect()
      retryTimer = undefined
    }
  }, [])
}

function isSignedOut(failure: unknown): boolean {
  return failure instanceof ApiError && failure.status === 401
}
