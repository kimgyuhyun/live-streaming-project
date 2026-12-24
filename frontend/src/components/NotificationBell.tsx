import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router'
import {
  fetchNotifications,
  fetchUnreadNotifications,
  markNotificationsRead,
  type NotificationItem,
} from '../api/notifications.ts'
import { BellIcon } from './icons.tsx'
import header from './Header.module.css'
import styles from './NotificationBell.module.css'

export default function NotificationBell({ memberId }: { memberId: number }) {
  return <MemberBell key={memberId} />
}

function MemberBell() {
  const root = useRef<HTMLDivElement>(null)
  const requests = useRef({ session: 0, count: 0, mounted: false })
  const [count, setCount] = useState(0)
  const [open, setOpen] = useState(false)
  const [items, setItems] = useState<NotificationItem[]>([])
  const [hasMore, setHasMore] = useState(false)
  const [loading, setLoading] = useState(false)
  const [failed, setFailed] = useState(false)
  const [readAt, setReadAt] = useState<string | null>(null)
  const [unreadAtOpen, setUnreadAtOpen] = useState<Set<number> | null>(null)

  async function refreshCount() {
    const request = ++requests.current.count
    const unread = await fetchUnreadNotifications().catch(() => null)
    if (requests.current.count === request) setCount(unread?.broadcastIds.length ?? 0)
  }

  useEffect(() => {
    const pending = requests.current
    pending.mounted = true
    void refreshCount()
    function refreshOnReturn() {
      if (document.visibilityState === 'visible') void refreshCount()
    }
    document.addEventListener('visibilitychange', refreshOnReturn)
    return () => {
      pending.mounted = false
      pending.session++
      pending.count++
      document.removeEventListener('visibilitychange', refreshOnReturn)
    }
  }, [])

  function close() {
    requests.current.session++
    setOpen(false)
    setItems([])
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
    const before = items.at(-1)?.broadcastId
    setLoading(true)
    setFailed(false)
    try {
      const page = await fetchNotifications(before)
      if (requests.current.session !== current) return
      setItems(previous => [...previous, ...page.items])
      setHasMore(page.hasMore)
      if (before !== undefined) return

      // 첫 조회에 포함된 번호만 읽는다. 뒤늦게 만들어진 작은 번호도 남겨 둔다.
      if (requests.current.count === countRequest) {
        requests.current.count++
        setCount(0)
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
      if (requests.current.mounted) void refreshCount()
    } catch {
      if (requests.current.session === current) setFailed(true)
    } finally {
      if (requests.current.session === current) setLoading(false)
    }
  }

  function toggle() {
    if (open) return close()
    setOpen(true)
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
        {count > 0 && <span className={styles.badge}>{count > 99 ? '99+' : count}</span>}
      </button>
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
