import type { VideoItem } from '../api/videos.ts'
import videoStyles from '../pages/VideoPage.module.css'
import { formatCount, formatDate, formatDuration } from '../pages/videoFormat.ts'
import tip from '../styles/tooltip.module.css'
import { BroadcastIcon, UserIcon } from './icons.tsx'
import styles from './VideoCard.module.css'

const THUMBS = [styles.thumb0, styles.thumb1, styles.thumb2, styles.thumb3]

// 다시보기 카드(썸네일 · 다시보기·시청된 라이브 · 길이 · 제목 · 조회수·날짜 · 태그).
// channelName이 있으면 제목 왼쪽에 프로필, 제목 아래에 채널 이름을 그린다(팔로잉 화면)
function VideoCard({ video, channelName, positionSeconds }: {
  video: VideoItem
  channelName?: string
  positionSeconds?: number
}) {
  const body = (
    <>
      {/* 두 줄을 넘는 제목은 잘리므로 마우스를 올리면 전체 제목을 보인다 */}
      <div className={`${tip.tooltip} ${tip.wrap} ${tip.alignStart}`} data-tooltip={video.title}>
        <p className={styles.cardTitle}>{video.title}</p>
      </div>
      {channelName && <p className={styles.meta}>{channelName}</p>}
      <p className={styles.meta}>
        조회수 {formatCount(video.views)} · {video.publishedAt && formatDate(video.publishedAt.slice(0, 10))}
      </p>
      <div className={styles.tags}>
        {video.tags.map((tag) => (
          <span key={tag} className={styles.tag}>
            {tag}
          </span>
        ))}
      </div>
    </>
  )

  return (
    <article className={styles.card}>
      <div className={`${styles.thumb} ${THUMBS[video.id % THUMBS.length]}`}>
        <BroadcastIcon className={styles.thumbIcon} />
        {video.imageName && (
          <img alt="" src={`/video-images/${video.imageName}`} className={videoStyles.thumbnail}
            onError={(event) => { event.currentTarget.hidden = true }} />
        )}
        <div className={styles.badges}>
          {video.kind === 'REPLAY' && <span className={`${styles.badge} ${styles.replay}`}>다시보기</span>}
          {video.kind === 'REPLAY' && video.liveViewers !== null && (
            <span className={styles.badge}>{formatCount(video.liveViewers)} 시청된 라이브</span>
          )}
        </div>
        {positionSeconds !== undefined && video.durationSeconds && (
          <progress className={styles.progress} aria-label="시청 진행률" max={100}
            value={positionSeconds * 100 / video.durationSeconds} />
        )}
        <span className={styles.duration}>
          {video.durationSeconds !== null && (video.kind === 'UPLOAD'
            ? formatDuration(video.durationSeconds).replace(/^0/, '')
            : formatDuration(video.durationSeconds))}
        </span>
      </div>
      {channelName ? (
        <div className={styles.info}>
          <UserIcon className={styles.avatar} />
          <div className={styles.text}>{body}</div>
        </div>
      ) : (
        body
      )}
    </article>
  )
}

export default VideoCard
