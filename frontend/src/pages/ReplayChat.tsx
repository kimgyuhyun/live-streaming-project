import { useEffect, useState } from 'react'
import { fetchReplayChat, type ReplayChatItem } from '../api/replayChat.ts'
import ChatAuthor from '../components/ChatAuthor.tsx'
import ChatDonation from '../components/ChatDonation.tsx'
import chat from '../components/ChatPanel.module.css'
import { useFollowLatest } from '../components/useFollowLatest.ts'
import styles from './VideoPage.module.css'

export default function ReplayChat({ videoId, player }: { videoId: number; player: HTMLVideoElement }) {
  const [visible, setVisible] = useState<ReplayChatItem[]>([])
  const [empty, setEmpty] = useState(false)
  const [failed, setFailed] = useState(false)
  const [retry, setRetry] = useState(0)
  const { listRef, handleScroll, follow } = useFollowLatest(visible)

  useEffect(() => {
    let request: AbortController | undefined
    let pending: ReplayChatItem[] = []
    let until = 0
    let ended = false
    let loading = false
    let error = false
    let paused = player.paused
    let position = Math.floor(player.currentTime * 1000)

    function show() {
      const index = pending.findIndex(item => item.atMs > position)
      const count = index < 0 ? pending.length : index
      if (count) {
        const next = pending.splice(0, count)
        setVisible(previous => [...previous, ...next].slice(-200))
      }
      if (!loading && !error && !ended && until - position < 15000) void load(until, false)
    }

    async function load(from: number, withBefore: boolean) {
      request?.abort()
      const controller = new AbortController()
      request = controller
      loading = true
      error = false
      setFailed(false)
      try {
        const page = await fetchReplayChat(videoId, from, withBefore, controller.signal)
        if (controller.signal.aborted) return
        if (withBefore) {
          pending = []
          follow()
          setVisible([])
        }
        pending.push(...page.items)
        setEmpty(!page.hasAny)
        ended = !page.hasAny || page.untilMs <= from || page.untilMs >= player.duration * 1000
        until = page.untilMs
        loading = false
        show()
      } catch {
        if (controller.signal.aborted) return
        error = true
        loading = false
        setFailed(true)
      }
    }

    function seeking() {
      request?.abort()
      pending = []
      loading = true
    }

    function seek() {
      position = Math.floor(player.currentTime * 1000)
      pending = []
      void load(position, true)
    }

    function time() {
      if (paused || player.seeking) return
      position = Math.floor(player.currentTime * 1000)
      show()
    }

    function play() {
      paused = false
      time()
    }

    function pause() {
      paused = true
    }

    player.addEventListener('play', play)
    player.addEventListener('pause', pause)
    player.addEventListener('timeupdate', time)
    player.addEventListener('seeking', seeking)
    player.addEventListener('seeked', seek)
    player.addEventListener('loadedmetadata', seek)
    if (player.readyState >= 1 || retry) seek()
    return () => {
      request?.abort()
      player.removeEventListener('play', play)
      player.removeEventListener('pause', pause)
      player.removeEventListener('timeupdate', time)
      player.removeEventListener('seeking', seeking)
      player.removeEventListener('seeked', seek)
      player.removeEventListener('loadedmetadata', seek)
    }
  }, [videoId, player, retry, follow])

  return (
    <>
      <div className={styles.messages} ref={listRef} onScroll={handleScroll}>
        {empty && <p>채팅이 없습니다</p>}
        {visible.map(item => item.type === 'DONATION' ? (
          <ChatDonation key={item.id} nickname={item.nickname} amount={item.amount!} text={item.text ?? undefined} />
        ) : (
          <p className={chat.message} key={item.id}>
            <ChatAuthor nickname={item.nickname} badge={item.badge} />
            <span>{item.text}</span>
          </p>
        ))}
      </div>
      {failed && (
        <div role="alert">
          <p>채팅을 불러오지 못했습니다</p>
          <button type="button" onClick={() => setRetry(value => value + 1)}>다시 시도</button>
        </div>
      )}
    </>
  )
}
