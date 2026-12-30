import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { useEffect, useRef, useState, type ReactNode } from 'react'
import { Link, Navigate } from 'react-router'
import { ApiError } from '../api/client.ts'
import { fetchFollowing, type FollowingChannel } from '../api/follows.ts'
import { ChatIcon, ChevronLeftIcon, ChevronRightIcon, HeartIcon, ImageIcon, UserIcon } from '../components/icons.tsx'
import { CategoryFollowButton, CategoryFollowNotice } from '../components/CategoryFollowButton.tsx'
import { useCategoryFollows } from '../components/useCategoryFollows.ts'
import LiveCard from '../components/LiveCard.tsx'
import ProfileImage from '../components/ProfileImage.tsx'
import { SAMPLE_POSTS, type PostSummary } from './samplePosts.ts'
import { formatDate } from './videoFormat.ts'
import { fetchFollowingVideos } from '../api/videos.ts'
import { fetchMe } from '../api/members.ts'
import { VideoList } from '../components/ChannelVideos.tsx'
import styles from './FollowingPage.module.css'

type Tab = 'all' | 'live' | 'videos' | 'channels' | 'categories'

const TABS: { id: Tab; label: string }[] = [
  { id: 'all', label: '전체' },
  { id: 'live', label: '라이브' },
  { id: 'videos', label: '최근 동영상' },
  { id: 'channels', label: '채널' },
  { id: 'categories', label: '카테고리' },
]

// 전체 탭에서 최근 동영상은 한 줄(넓은 화면에서 5개)만 보인다. 나머지는 최근 동영상 탭에서 본다
const VIDEOS_IN_ALL = 5

// 팔로잉(사이드바 "팔로잉" → /following, 내 계정 > 팔로잉 채널 → /me/following).
// 탭: 전체(라이브 → 최근 동영상 → 최근 소식 → 오프라인) / 라이브 / 최근 동영상 / 채널 / 카테고리.
// 채널은 서버가 방송 중 먼저, 각 묶음은 최근 팔로우 순으로 20개씩 준다(#38). "더 보기"는 받은 개수를 offset으로
// 다음 묶음을 이어 붙인다. 최근 소식은 예시 데이터다. 비로그인(401)이면 로그인 화면으로 보낸다
function FollowingPage() {
  const [tab, setTab] = useState<Tab>('all')
  const me = useQuery({ queryKey: ['me'], queryFn: fetchMe, enabled: false })
  const following = useInfiniteQuery({
    queryKey: ['following', me.data?.id],
    queryFn: ({ pageParam }) => fetchFollowing(pageParam),
    initialPageParam: 0,
    getNextPageParam: (last, pages) => (last.hasMore ? pages.reduce((sum, page) => sum + page.items.length, 0) : undefined),
    // 401은 다시 물어도 같다
    retry: false,
  })

  if (following.error instanceof ApiError && following.error.status === 401) return <Navigate to="/login" replace />

  const channels = following.data?.pages.flatMap((page) => page.items) ?? []
  const lives = channels.filter((channel) => channel.live)
  const offline = channels.filter((channel) => !channel.live)

  const more = following.hasNextPage && (
    <div className={styles.more}>
      <button
        className={styles.moreButton}
        type="button"
        onClick={() => following.fetchNextPage()}
        disabled={following.isFetchingNextPage}
      >
        더 보기
      </button>
    </div>
  )
  const seeAll = (target: Tab) => (
    <button className={styles.seeAll} type="button" onClick={() => setTab(target)}>
      전체보기
    </button>
  )

  return (
    <div className={styles.page}>
      <h1 className={styles.title}>팔로잉</h1>
      <div className={styles.tabs}>
        {TABS.map(({ id, label }) => (
          <button
            key={id}
            className={`${styles.tab} ${tab === id ? styles.tabActive : ''}`}
            type="button"
            aria-pressed={tab === id}
            onClick={() => setTab(id)}
          >
            {label}
          </button>
        ))}
      </div>

      {tab === 'categories' && <FollowingCategories />}
      {tab !== 'categories' && following.isSuccess &&
        (channels.length === 0 && tab !== 'videos' ? (
          <p className={styles.empty}>팔로우한 채널이 없습니다.</p>
        ) : (
          <>
            {(tab === 'live' || (tab === 'all' && lives.length > 0)) && (
              <Section
                label="라이브"
                title={
                  <>
                    라이브 <span className={styles.count}>{lives.length}</span>
                  </>
                }
                more={tab === 'all' && seeAll('live')}
              >
                {lives.length > 0 ? (
                  <ul className={styles.grid}>
                    {lives.map((channel) => (
                      <li key={channel.channelId}>
                        <LiveCard
                          live={{
                            title: channel.title,
                            channelName: channel.name,
                            profileImage: channel.profileImage,
                            previewImage: channel.previewImage,
                          }}
                          to={`/channels/${channel.channelId}`}
                          channelId={channel.channelId}
                        />
                      </li>
                    ))}
                  </ul>
                ) : (
                  <p className={styles.empty}>지금 방송 중인 채널이 없습니다.</p>
                )}
                {tab === 'live' && offline.length === 0 && more}
              </Section>
            )}

            {(tab === 'all' || tab === 'videos') && (
              <Section label="최근 동영상" title="최근 동영상" more={tab === 'all' && seeAll('videos')}>
                <VideoList
                  queryKey={['followingVideos', me.data?.id]}
                  fetchPage={fetchFollowingVideos}
                  preview={tab === 'all' ? VIDEOS_IN_ALL : undefined}
                />
              </Section>
            )}

            {tab === 'all' && (
              <Section label="최근 소식" title="최근 소식">
                <PostRow posts={SAMPLE_POSTS} />
              </Section>
            )}

            {tab === 'all' && (offline.length > 0 || following.hasNextPage) && (
              <Section label="오프라인" title="오프라인" more={seeAll('channels')}>
                <ChannelRow channels={offline} />
                {more}
              </Section>
            )}

            {tab === 'channels' && (
              <Section label="채널" title="채널">
                <ChannelRow channels={channels} />
                {more}
              </Section>
            )}
          </>
        ))}
      {following.isSuccess && channels.length === 0 && tab === 'all' && (
        <Section label="최근 동영상" title="최근 동영상">
          <p className={styles.empty}>아직 동영상이 없습니다</p>
        </Section>
      )}
    </div>
  )
}

function FollowingCategories() {
  const follows = useCategoryFollows()
  return (
    <>
      <CategoryFollowNotice follows={follows} />
      {follows.list.data && (
        follows.items.length === 0 ? (
          <Link className={styles.categoryLink} to="/categories">카테고리 목록 보기</Link>
        ) : (
          <ul>
            {follows.items.map((category) => (
              <li key={category.id} className={styles.categoryRow}>
                <Link className={styles.categoryLink} to={`/lives?categoryId=${category.id}`}>{category.name}</Link>
                <CategoryFollowButton category={category} follows={follows} />
              </li>
            ))}
          </ul>
        )
      )}
    </>
  )
}

function Section({ label, title, more, children }: { label: string; title: ReactNode; more?: ReactNode; children: ReactNode }) {
  return (
    <section className={styles.section} aria-label={label}>
      <div className={styles.sectionHead}>
        <h2 className={styles.sectionTitle}>{title}</h2>
        {more}
      </div>
      {children}
    </section>
  )
}

// 동그란 프로필 + 이름. 방송 중이면 빨간 테두리·LIVE와 이름 아래 방송 제목(#38)
function ChannelRow({ channels }: { channels: FollowingChannel[] }) {
  return (
    <ul className={styles.channels}>
      {channels.map((channel) => (
        <li key={channel.channelId}>
          <Link className={styles.channel} to={`/channels/${channel.channelId}`}>
            <span className={`${styles.channelAvatar} ${channel.live ? styles.channelLive : ''}`}>
              <ProfileImage
                image={channel.profileImage}
                iconClassName={styles.channelIcon}
                photoClassName={styles.channelPhoto}
              />
              {channel.live && <span className={styles.liveTag}>LIVE</span>}
            </span>
            <span className={styles.channelName}>{channel.name}</span>
            {channel.live && <span className={styles.channelTitle}>{channel.title}</span>}
          </Link>
        </li>
      ))}
    </ul>
  )
}

// 소식 카드를 가로로 늘어놓고 양옆 화살표로 넘긴다
function PostRow({ posts }: { posts: PostSummary[] }) {
  const rowRef = useRef<HTMLUListElement>(null)
  const [edge, setEdge] = useState({ start: true, end: false })

  function updateEdge() {
    const row = rowRef.current
    if (!row) return
    setEdge({ start: row.scrollLeft <= 0, end: row.scrollLeft + row.clientWidth >= row.scrollWidth - 1 })
  }

  // 처음 그릴 때 카드가 칸 안에 다 들어가면 다음 화살표를 숨긴다
  useEffect(updateEdge, [])

  function scroll(direction: 1 | -1) {
    const row = rowRef.current
    row?.scrollBy({ left: direction * row.clientWidth, behavior: 'smooth' })
  }

  return (
    <div className={styles.postWrap}>
      <ul className={styles.posts} ref={rowRef} onScroll={updateEdge}>
        {posts.map((post) => (
          <li key={post.id}>
            <article className={styles.post}>
              <div className={styles.postHead}>
                <UserIcon className={styles.postAvatar} />
                <div className={styles.postWho}>
                  <span className={styles.postChannel}>{post.channelName}</span>
                  <span className={styles.postDate}>{formatDate(post.publishedAt)}</span>
                </div>
              </div>
              <div className={styles.postBody}>
                <p className={styles.postText}>{post.body}</p>
                {post.hasImage && (
                  <span className={styles.postImage}>
                    <ImageIcon className={styles.postImageIcon} />
                  </span>
                )}
              </div>
              <div className={styles.postStats}>
                <span className={styles.postStat} aria-label={`좋아요 ${post.likes}`}>
                  <HeartIcon className={styles.postStatIcon} />
                  {post.likes}
                </span>
                <span className={styles.postStat} aria-label={`댓글 ${post.comments}`}>
                  <ChatIcon className={styles.postStatIcon} />
                  {post.comments}
                </span>
              </div>
            </article>
          </li>
        ))}
      </ul>
      {!edge.start && (
        <button className={`${styles.arrow} ${styles.arrowPrev}`} type="button" aria-label="이전 소식" onClick={() => scroll(-1)}>
          <ChevronLeftIcon className={styles.arrowIcon} />
        </button>
      )}
      {!edge.end && (
        <button className={`${styles.arrow} ${styles.arrowNext}`} type="button" aria-label="다음 소식" onClick={() => scroll(1)}>
          <ChevronRightIcon className={styles.arrowIcon} />
        </button>
      )}
    </div>
  )
}

export default FollowingPage
