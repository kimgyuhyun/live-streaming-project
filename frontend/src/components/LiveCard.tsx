import { useState, type ReactElement } from 'react'
import { Link } from 'react-router'
import type { Category } from '../api/categories.ts'
import { formatViewers } from '../pages/formatViewers.ts'
import { BroadcastIcon } from './icons.tsx'
import styles from './LiveCard.module.css'
import ProfileImage from './ProfileImage.tsx'

// 카드에 그리는 값. 방송 목록 API 항목에서 옮겨 담는다.
// viewers가 없으면(집계가 멈춘 목록) 시청자 수를 그리지 않는다
export interface LiveCardData {
  title: string
  channelName: string
  viewers?: number
  tags?: string[]
  category?: Category | null
  profileImage?: string | null
  previewImage?: string | null
}

// 방송 중 카드(썸네일 · LIVE·시청자 수 · 프로필 · 제목 · 채널 이름 · 태그). 메인 인기 LIVE와 전체 방송이 쓴다.
// 전체 방송에서 태그 버튼은 채널 링크 밖에 둔다.
function LiveCard({ live, to, channelId, onTagClick }: {
  live: LiveCardData
  to?: string
  channelId?: number
  onTagClick?: (tag: string) => void
}): ReactElement {
  const thumbnailUrl = channelId === undefined ? undefined : `/thumbnails/live/${channelId}.jpg`
  const [image, setImage] = useState<{ url: string; status: 'loaded' | 'failed' }>()
  const status = image?.url === thumbnailUrl ? image?.status : undefined

  const body = (
    <>
      <div className={styles.thumbnail}>
        {status !== 'loaded' && (
          <span className={styles.thumbnailImage} role="img" aria-label="기본 썸네일">
            <BroadcastIcon className={styles.thumbnailIcon} />
          </span>
        )}
        {thumbnailUrl && status !== 'failed' && (
          <img
            className={styles.thumbnailPhoto}
            src={thumbnailUrl}
            alt=""
            hidden={status !== 'loaded'}
            onLoad={() => setImage({ url: thumbnailUrl, status: 'loaded' })}
            onError={() => setImage({ url: thumbnailUrl, status: 'failed' })}
          />
        )}
        <span className={styles.badges}>
          <span className={styles.liveBadge}>LIVE</span>
          {live.viewers !== undefined && <span className={styles.viewerBadge}>{formatViewers(live.viewers)}</span>}
        </span>
      </div>
      <div className={styles.info}>
        <ProfileImage
          image={live.profileImage}
          iconClassName={styles.avatar}
          photoClassName={`${styles.avatar} ${styles.avatarPhoto}`}
        />
        <div className={styles.text}>
          <h3 className={styles.title}>{live.title}</h3>
          <p className={styles.channelName}>{live.channelName}</p>
          {live.category && <p className={styles.channelName}>{live.category.name}</p>}
        </div>
      </div>
    </>
  )
  const card = (
    <article className={styles.card}>
      {to && onTagClick ? <Link className={styles.card} to={to}>{body}</Link> : body}
      {live.tags && live.tags.length > 0 && (
        <ul className={styles.tags}>
          {live.tags.map((tag) => (
            <li key={tag}>
              {onTagClick ? (
                <button type="button" className={styles.tag} aria-label={tag + ' 추가'} onClick={() => onTagClick(tag)}>
                  {tag}
                </button>
              ) : <span className={styles.tag}>{tag}</span>}
            </li>
          ))}
        </ul>
      )}
    </article>
  )
  return to && !onTagClick ? <Link to={to}>{card}</Link> : card
}

export default LiveCard
