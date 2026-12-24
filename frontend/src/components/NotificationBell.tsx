import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import { Link, matchPath, useLocation } from 'react-router'
import { ApiError } from '../api/client.ts'
import {
  fetchNotifications,
  fetchUnreadNotifications,
  markNotificationsRead,
  type NewNotification,
  type NotificationItem,
} from '../api/notifications.ts'
import { BellIcon } from './icons.tsx'
import header from './Header.module.css'
import styles from './NotificationBell.module.css'
import { useNotificationStream } from './useNotificationStream.ts'

const NOTICE_MS = 5000

export default function NotificationBell({ memberId }: { memberId: number }) {
  return <MemberBell key={memberId} />
}

function MemberBell() {
  const root = useRef<HTMLDivElement>(null)
  const requests = useRef({ session: 0, count: 0, mounted: false })
  // 목록에서 받았거나 읽음 처리한 알림. 뒤늦게 연결로 오면 버린다
  const listed = useRef(new Set<number>())
  // 안 읽은 것을 읽는 동안 연결로 온 알림. 응답에 없을 수 있어 합친다
  const arrived = useRef(new Set<number>())
  const queryClient = useQueryClient()
  const { pathname } = useLocation()
  // 같은 알림이 조회와 연결 두 길로 와도 한 번만 세도록 방송 번호로 모은다
  const [unread, setUnread] = useState<ReadonlySet<number>>(new Set())
  const [notice, setNotice] = useState<NewNotification | null>(null)
  const [open, setOpen] = useState(false)
  const [items, setItems] = useState<NotificationItem[]>([])
  const [before, setBefore] = useState<number>()
  const [hasMore, setHasMore] = useState(false)
  const [loading, setLoading] = useState(false)
  const [failed, setFailed] = useState(false)
  const [readAt, setReadAt] = useState<string | null>(null)
  const [unreadAtOpen, setUnreadAtOpen] = useState<Set<number> | null>(null)

  async function readUnread() {
    const request = ++requests.current.count
    arrived.current.clear()
    try {
      const { broadcastIds } = await fetchUnreadNotifications()
      if (requests.current.count === request) setUnread(new Set([...broadcastIds, ...arrived.current]))
    } catch (failure) {
      if (requests.current.count === request) {
        setUnread(new Set(arrived.current))
        // 로그인이 풀렸으면 로그아웃한 화면으로 바꾼다. 비우는 범위는 Header의 로그아웃과 같다
        if (failure instanceof ApiError && failure.status === 401) {
          void queryClient.resetQueries({ predicate: (query) => query.queryKey[0] !== 'channel' })
        }
      }
      throw failure
    }
  }

  function refreshCount() {
    // 못 읽으면 숫자만 보이지 않는다
    readUnread().catch(() => {})
  }

  function isViewing(channelId: number) {
    return matchPath('/channels/:channelId', pathname)?.params.channelId === String(channelId)
  }

  async function receive(item: NewNotification) {
    const id = item.broadcastId
    if (listed.current.has(id)) return
    if (!open) {
      arrived.current.add(id)
      setUnread(previous => new Set(previous).add(id))
      if (!isViewing(item.channelId)) setNotice(item)
      return
    }
    listed.current.add(id)
    setItems(previous => [{ ...item, readAt: null }, ...previous])
    try {
      await markNotificationsRead([id])
    } catch {
      // 목록은 유지하고 아래에서 서버가 센 숫자로 복원한다.
    }
    if (requests.current.mounted) refreshCount()
  }

  // 연결이 열릴 때마다 안 읽은 것을 읽으므로 처음 보일 때와 탭으로 돌아올 때도 숫자가 맞춰진다
  useNotificationStream({ onNotification: item => void receive(item), readUnread })

  useEffect(() => {
    const pending = requests.current
    pending.mounted = true
    function clearNotice() {
      if (document.visibilityState !== 'visible') setNotice(null)
    }
    document.addEventListener('visibilitychange', clearNotice)
    return () => {
      pending.mounted = false
      pending.session++
      pending.count++
      document.removeEventListener('visibilitychange', clearNotice)
    }
  }, [])

  useEffect(() => {
    if (!notice) return
    const timer = window.setTimeout(() => setNotice(null), NOTICE_MS)
    return () => window.clearTimeout(timer)
  }, [notice])

  function close() {
    requests.current.session++
    setOpen(false)
    setItems([])
    setBefore(undefined)
    setReadAt(null)
    setUnreadAtOpen(null)
    setHasMore(false)
  }

  useEffect(() => {
    if (!open) return
    function outside(event: MouseEvent) {
      if (!root.current?.contains(event.target as Node)) close()
    }
    function escape(event: KeyboardEvent) {
      if (event.key === 'Escape') close()
    }
    document.addEventListener('mousedown', outside)
    document.addEventListener('keydown', escape)
    return () => {
      document.removeEventListener('mousedown', outside)
      document.removeEventListener('keydown', escape)
    }
  }, [open])

  async function load() {
    const current = requests.current.session
    const countRequest = requests.current.count
    setLoading(true)
    setFailed(false)
    try {
      const page = await fetchNotifications(before)
      if (requests.current.session !== current) return
      for (const id of [...page.items.map(item => item.broadcastId), ...page.unreadBroadcastIds]) listed.current.add(id)
      // 연결로 먼저 받아 맨 위에 넣은 알림이 이 묶음에도 있을 수 있다
      setItems(previous => [
        ...previous,
        ...page.items.filter(item => !previous.some(shown => shown.broadcastId === item.broadcastId)),
      ])
      setBefore(page.items.at(-1)?.broadcastId)
      setHasMore(page.hasMore)
      if (before !== undefined) return

      // 첫 조회에 포함된 번호만 읽는다. 뒤늦게 만들어진 작은 번호도 남겨 둔다.
      if (requests.current.count === countRequest) {
        requests.current.count++
        setUnread(new Set())
      }
      if (!page.items.length || !page.unreadBroadcastIds.length) return
      // 다른 탭이 먼저 읽으면 이 탭에는 읽음 시각이 돌아오지 않는다.
      setUnreadAtOpen(new Set(page.unreadBroadcastIds))
      try {
        const marked = await markNotificationsRead(page.unreadBroadcastIds)
        if (requests.current.session === current) setReadAt(marked.readAt)
      } catch {
        // 목록은 유지하고 아래에서 서버가 센 숫자로 복원한다.
      }
      if (requests.current.mounted) refreshCount()
    } catch {
      if (requests.current.session === current) setFailed(true)
    } finally {
      if (requests.current.session === current) setLoading(false)
    }
  }

  function toggle() {
    if (open) return close()
    setOpen(true)
    setNotice(null)
    void load()
  }

  return (
    <div ref={root}>
      <button
        type="button"
        className={`${header.iconButton} ${styles.bell}`}
        aria-label="알림"
        aria-expanded={open}
        onClick={toggle}
      >
        <BellIcon className={header.icon} />
        {unread.size > 0 && <span className={styles.badge}>{unread.size > 99 ? '99+' : unread.size}</span>}
      </button>
      {notice && !isViewing(notice.channelId) && (
        <div className={styles.notice} role="status">
          <Link className={styles.item} to={`/channels/${notice.channelId}`} onClick={() => setNotice(null)}>
            <strong>{notice.channelName}</strong>
            <span className={styles.title}>{notice.title}</span>
          </Link>
        </div>
      )}
      {open && (
        <section className={styles.inbox} aria-label="알림함" aria-busy={loading}>
          <h2>알림함</h2>
          {items.map(item => (
            <Link className={styles.item} key={item.broadcastId} to={`/channels/${item.channelId}`} onClick={close}>
              <strong>{item.channelName}</strong>
              {(item.readAt === null || item.readAt === readAt || unreadAtOpen?.has(item.broadcastId)) && (
                <span className={styles.fresh}>새 알림</span>
              )}
              <span className={styles.title}>{item.title}</span>
              <time dateTime={item.startedAt}>{new Date(item.startedAt).toLocaleString('ko-KR')}</time>
            </Link>
          ))}
          {failed && <p role="alert">알림을 불러오지 못했습니다</p>}
          {!loading && !failed && !items.length && <p>받은 알림이 없습니다</p>}
          {(failed || hasMore) && (
            <button type="button" disabled={loading} onClick={load}>
              {failed ? '다시 시도' : '더 보기'}
            </button>
          )}
        </section>
      )}
    </div>
  )
}
