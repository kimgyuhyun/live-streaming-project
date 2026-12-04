import { useState, type ReactElement } from 'react'
import { Link } from 'react-router'
import type { Category } from '../api/categories.ts'
import { formatViewers } from '../pages/sampleHome.ts'
import { BroadcastIcon, UserIcon } from './icons.tsx'
import styles from './LiveCard.module.css'

// 카드에 그리는 값. 예시 데이터(LiveSummary)와 방송 목록 API 항목이 같이 쓴다.
// viewers가 없으면(집계가 멈춘 목록) 시청자 수를 그리지 않는다
export interface LiveCardData {
  title: string
  channelName: string
  viewers?: number
  tags?: string[]
  category?: Category | null
}

// 방송 중 카드(썸네일 · LIVE·시청자 수 · 프로필 · 제목 · 채널 이름 · 태그). 메인 인기 LIVE와 전체 방송이 쓴다.
// to가 있으면 카드 전체가 그 주소로 가는 링크다
function LiveCard({ live, to, channelId }: { live: LiveCardData; to?: string; channelId?: number }): ReactElement {
  const thumbnailUrl = channelId === undefined ? undefined : `/thumbnails/live/${channelId}.jpg`
  const [image, setImage] = useState<{ url: string; status: 'loaded' | 'failed' }>()
  const status = image?.url === thumbnailUrl ? image?.status : undefined

  const card = (
    <article className={styles.card}>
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
        <UserIcon className={styles.avatar} />
        <div className={styles.text}>
          <h3 className={styles.title}>{live.title}</h3>
          <p className={styles.channelName}>{live.channelName}</p>
          {live.category && <p className={styles.channelName}>{live.category.name}</p>}
          {live.tags && live.tags.length > 0 && (
            <ul className={styles.tags}>
              {live.tags.map((tag) => (
                <li key={tag} className={styles.tag}>
                  {tag}
                </li>
              ))}
            </ul>
          )}
        </div>
      </div>
    </article>
  )
  return to ? <Link to={to}>{card}</Link> : card
}

export default LiveCard
