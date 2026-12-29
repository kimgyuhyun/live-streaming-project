import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useParams } from 'react-router'
import { ApiError, errorMessage } from '../api/client.ts'
import { fetchMe, type MyInfoResponse } from '../api/members.ts'
import { fetchVideo, recordView, savePosition } from '../api/videos.ts'
import { viewerNumber } from './watchUrl.ts'
import ProfileImage from '../components/ProfileImage.tsx'
import FollowButton from './FollowButton.tsx'
import ReplayChat from './ReplayChat.tsx'
import VideoComments from './VideoComments.tsx'
import { formatDuration } from './videoFormat.ts'
import { writeHistory } from './videoHistory.ts'
import styles from './VideoPage.module.css'

export default function VideoPage() {
  const id = Number(useParams().videoId)
  const me = useQuery({ queryKey: ['me'], queryFn: fetchMe, enabled: false })
  if (me.isLoading) return <p>불러오는 중입니다</p>
  return <Playback key={`${id}:${me.data?.id}`} id={id} memberId={me.data?.id} />
}

function Playback({ id, memberId }: { id: number; memberId?: number }) {
  const client = useQueryClient()
  const position = useRef<number | null>(null)
  const player = useRef<HTMLVideoElement | null>(null)
  const timer = useRef<number | undefined>(undefined)
  const renewed = useRef(false)
  const counted = useRef(false)
  const [failed, setFailed] = useState(false)
  const [chatPlayer, setChatPlayer] = useState<HTMLVideoElement | null>(null)
  const [collapsed, setCollapsed] = useState(false)
  const query = useQuery({
    queryKey: ['video', id, memberId],
    queryFn: () => fetchVideo(id),
    retry: false,
    gcTime: 0,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  })
  const save = useCallback(() => {
    if (!memberId || !counted.current || !player.current) return
    if (client.getQueryData<MyInfoResponse>(['me'])?.id !== memberId) return
    // 정지·탐색·이탈이 겹쳐도 이전 요청이 마지막 위치를 덮지 않게 순서대로 보낸다.
    const seconds = Math.floor(player.current.currentTime)
    // 저장이 실패해도 재생과 다음 저장은 계속한다.
    void writeHistory(memberId, () => savePosition(id, seconds, memberId)).catch(() => {})
  }, [client, id, memberId])

  function stop() {
    window.clearInterval(timer.current)
    timer.current = undefined
  }

  useEffect(() => {
    if (!memberId) return
    window.addEventListener('pagehide', save)
    return () => {
      stop()
      window.removeEventListener('pagehide', save)
      save()
    }
  }, [memberId, save])

  if (query.isPending) return <p>불러오는 중입니다</p>
  if (query.error instanceof ApiError && query.error.status === 404) return <p>볼 수 없는 동영상입니다</p>
  if (query.isError || failed) {
    return (
      <div className={styles.failure} role="alert">
        <p>{failed ? '동영상 저장소에서 영상을 불러오지 못했습니다' : errorMessage(query.error)}</p>
        <button type="button" disabled={query.isFetching} onClick={async () => {
          renewed.current = false
          await query.refetch()
          setFailed(false)
        }}>다시 시도</button>
      </div>
    )
  }
  const { video, playbackUrl, category, resumeSeconds } = query.data
  const channel = video.channel
  return (
    <div className={styles.layout}>
      <article className={styles.page}>
        <video
          key={query.dataUpdatedAt}
          ref={setChatPlayer}
          className={styles.player}
          controls autoPlay playsInline
          src={playbackUrl}
          poster={video.imageName ? `/video-images/${video.imageName}` : undefined}
          onLoadedMetadata={(event) => {
            event.currentTarget.currentTime = position.current ?? resumeSeconds
          }}
          onPause={() => {
            stop()
            save()
          }}
          onSeeked={save}
          onPlaying={(event) => {
            player.current = event.currentTarget
            renewed.current = false
            if (!counted.current) {
              counted.current = true
              // 조회수 전송 실패와 관계없이 재생을 계속한다.
              void recordView(id, viewerNumber()).catch(() => {})
              save()
            }
            if (memberId && timer.current === undefined) timer.current = window.setInterval(save, 30000)
          }}
          onError={(event) => {
            stop()
            if (renewed.current) {
              setFailed(true)
              return
            }
            position.current = event.currentTarget.currentTime
            renewed.current = true
            void query.refetch()
          }}
        />
        {video.partial && <p className={styles.meta}>방송의 일부만 저장되었습니다</p>}
        <h1>{video.title}</h1>
        <div className={styles.meta}>
          <span>조회수 {video.views}회</span>
          {video.durationSeconds !== null && <span>{formatDuration(video.durationSeconds)}</span>}
          {video.publishedAt && <time dateTime={video.publishedAt}>{video.publishedAt.slice(0, 10).replaceAll('-', '.')}</time>}
          {category && <span>{category.name}</span>}
          {video.tags.map((tag) => <span className={styles.tag} key={tag}>{tag}</span>)}
        </div>
        <div className={styles.channel}>
          <Link to={`/channels/${channel.id}`}>
            <ProfileImage image={channel.profileImage} iconClassName={styles.avatar} photoClassName={styles.avatar} />
            {channel.name}
          </Link>
          <FollowButton channelId={channel.id} channelName={channel.name} />
        </div>
        <VideoComments videoId={id} memberId={memberId} />
      </article>
      {video.kind === 'REPLAY' && chatPlayer && (
        <aside className={styles.replay} aria-label="채팅">
          <button type="button" aria-expanded={!collapsed} onClick={() => setCollapsed(value => !value)}>
            {collapsed ? '채팅 펼치기' : '채팅 접기'}
          </button>
          <div hidden={collapsed} className={styles.chatBody}>
            <ReplayChat videoId={id} player={chatPlayer} />
          </div>
        </aside>
      )}
    </div>
  )
}
