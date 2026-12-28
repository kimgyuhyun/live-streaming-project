import { useQuery } from '@tanstack/react-query'
import { useRef, useState } from 'react'
import { Link, useParams } from 'react-router'
import { ApiError, errorMessage } from '../api/client.ts'
import { fetchMe } from '../api/members.ts'
import { fetchVideo, recordView } from '../api/videos.ts'
import { viewerNumber } from './watchUrl.ts'
import ProfileImage from '../components/ProfileImage.tsx'
import FollowButton from './FollowButton.tsx'
import { formatDuration } from './sampleVideos.ts'
import styles from './VideoPage.module.css'

export default function VideoPage() {
  const id = Number(useParams().videoId)
  return <Playback key={id} id={id} />
}

function Playback({ id }: { id: number }) {
  const position = useRef(0)
  const renewed = useRef(false)
  const counted = useRef(false)
  const [failed, setFailed] = useState(false)
  const me = useQuery({ queryKey: ['me'], queryFn: fetchMe, enabled: false })
  const query = useQuery({
    queryKey: ['video', id, me.data?.id],
    enabled: !me.isLoading,
    queryFn: () => fetchVideo(id),
    retry: false,
    gcTime: 0,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  })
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
  const { video, playbackUrl, category } = query.data
  const channel = video.channel
  return (
    <article className={styles.page}>
      <video
        key={query.dataUpdatedAt}
        className={styles.player}
        controls autoPlay playsInline
        src={playbackUrl}
        poster={video.imageName ? `/video-images/${video.imageName}` : undefined}
        onLoadedMetadata={(event) => { event.currentTarget.currentTime = position.current }}
        onPlaying={() => {
          renewed.current = false
          if (!counted.current) {
            counted.current = true
            // 조회수 전송 실패와 관계없이 재생을 계속한다.
            void recordView(id, viewerNumber()).catch(() => {})
          }
        }
        onError={(event) => {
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
    </article>
  )
}
