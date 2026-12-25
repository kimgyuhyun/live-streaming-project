import { useEffect, useState, type ComponentType, type ReactNode } from 'react'
import { Link } from 'react-router'
import { fetchBroadcasts, type LiveCategory } from '../api/broadcasts.ts'
import {
  ChatIcon,
  DocumentIcon,
  GridIcon,
  HeartIcon,
  PencilIcon,
  VolumeIcon,
} from '../components/icons.tsx'
import LiveCard from '../components/LiveCard.tsx'
import LiveCategoriesError from '../components/LiveCategoriesError.tsx'
import { useLiveCategories } from '../components/useLiveCategories.ts'
import { mergeBroadcastPage, nextBroadcastRequest, type BroadcastListState } from './broadcastList.ts'
import { formatViewers } from './formatViewers.ts'
import styles from './HomePage.module.css'

// 보이는 카테고리 수
const CATEGORIES_SHOWN = 10

// 메인 화면: 인기 LIVE(지금 방송 중, 시청자 수가 많은 순 — 확정 사양 9절, #41) → 이런 카테고리는 어때요?(방송이 있는 카테고리, 서버가 준 인기순, #165)
// 인기 LIVE는 서버가 정렬한 20개씩. "더 보기"는 같은 판의 다음 묶음을 이어 붙이고, 판이 바뀌어 오면 목록을 새로 그린다
function HomePage() {
  const [lives, setLives] = useState<BroadcastListState | null>(null)
  const [loadingMore, setLoadingMore] = useState(false)
  const { categories, failed, fetching, refresh } = useLiveCategories()

  useEffect(() => {
    let active = true
    fetchBroadcasts().then((response) => {
      if (active) setLives(mergeBroadcastPage(null, null, response))
    })
    return () => {
      active = false
    }
  }, [])

  async function loadMore(current: BroadcastListState) {
    const request = nextBroadcastRequest(current)
    setLoadingMore(true)
    try {
      const response = await fetchBroadcasts(request)
      setLives((state) => mergeBroadcastPage(state, request, response))
    } finally {
      setLoadingMore(false)
    }
  }

  return (
    <div className={styles.page}>
      <h1 className={styles.srOnly}>메인</h1>
      <Section
        title="인기 LIVE"
        more={
          <Link className={styles.moreButton} to="/lives">
            전체보기
          </Link>
        }
      >
        {lives &&
          (lives.items.length > 0 ? (
            <ul className={styles.liveGrid}>
              {lives.items.map((live) => (
                <li key={live.broadcastId}>
                  <LiveCard
                    live={{
                      title: live.title,
                      channelName: live.channelName,
                      viewers: live.viewerCount,
                      category: live.category,
                      tags: live.tags,
                      profileImage: live.profileImage,
                      previewImage: live.previewImage,
                    }}
                    to={`/channels/${live.channelId}`}
                    channelId={live.channelId}
                  />
                </li>
              ))}
            </ul>
          ) : (
            <p className={styles.empty}>지금 방송 중인 채널이 없습니다</p>
          ))}
        {lives?.hasMore && (
          <div className={styles.loadMore}>
            <button
              className={styles.loadMoreButton}
              type="button"
              onClick={() => loadMore(lives)}
              disabled={loadingMore}
            >
              더 보기
            </button>
          </div>
        )}
      </Section>
      <Section
        title="이런 카테고리는 어때요?"
        more={
          <Link className={styles.moreButton} to="/categories">
            전체보기
          </Link>
        }
      >
        {failed && <LiveCategoriesError fetching={fetching} onRetry={refresh} />}
        {categories &&
          (categories.length > 0 ? (
            <ul className={styles.categoryGrid}>
              {categories.slice(0, CATEGORIES_SHOWN).map((category) => (
                <li key={category.categoryId}>
                  <CategoryCard category={category} />
                </li>
              ))}
            </ul>
          ) : (
            <p className={styles.empty}>지금 방송 중인 카테고리가 없습니다</p>
          ))}
      </Section>
    </div>
  )
}

function Section({ title, more, children }: { title: string; more: ReactNode; children: ReactNode }) {
  return (
    <section className={styles.section} aria-label={title}>
      <div className={styles.sectionHead}>
        <h2 className={styles.sectionTitle}>{title}</h2>
        {more}
      </div>
      {children}
    </section>
  )
}

// 카테고리 그림 대신 선 아이콘을 둔다(게임 표지 같은 다른 회사 그림은 쓰지 않는다)
const CATEGORY_ICONS: Record<string, ComponentType<{ className?: string }>> = {
  '저스트 채팅': ChatIcon,
  음악: VolumeIcon,
  그림: PencilIcon,
  운동: HeartIcon,
  공부: DocumentIcon,
}

function CategoryCard({ category }: { category: LiveCategory }) {
  const Icon = CATEGORY_ICONS[category.name] ?? GridIcon
  return (
    <Link className={styles.categoryLink} to={`/lives?categoryId=${category.categoryId}`}>
      <article className={styles.categoryCard}>
        <div className={styles.poster}>
          <Icon className={styles.posterIcon} />
          {category.viewerCount !== undefined && (
            <span className={styles.categoryBadge}>
              <span className={styles.liveDot} aria-hidden="true" />
              {formatViewers(category.viewerCount)}
            </span>
          )}
        </div>
        <h3 className={styles.categoryName}>{category.name}</h3>
        <p className={styles.liveCount}>라이브 {category.liveCount.toLocaleString('ko-KR')}개</p>
      </article>
    </Link>
  )
}

export default HomePage
