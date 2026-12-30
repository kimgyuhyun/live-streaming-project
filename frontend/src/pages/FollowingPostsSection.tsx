import { useQuery } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import { Link, Navigate, useLocation } from 'react-router'
import { fetchFollowingPosts, type FollowingPost } from '../api/community.ts'
import { ApiError, errorMessage } from '../api/client.ts'
import { ChatIcon, ChevronLeftIcon, ChevronRightIcon, HeartIcon, UserIcon } from '../components/icons.tsx'
import styles from './FollowingPage.module.css'

export function FollowingPostsSection({ memberId }: { memberId: number }) {
  const news = useQuery({
    queryKey: ['community', 'following', memberId],
    queryFn: ({ signal }) => fetchFollowingPosts(signal),
    refetchOnMount: 'always',
    retry: false,
    gcTime: 0,
  })
  if (news.error instanceof ApiError && news.error.status === 401) return <Navigate to="/login" replace />
  return (
    <section className={styles.section} aria-label="최근 소식">
      <h2 className={styles.sectionTitle}>최근 소식</h2>
      {news.isPending && <p>불러오는 중입니다</p>}
      {news.isError && (
        <div role="alert">
          {errorMessage(news.error)}
          <button className={styles.moreButton} type="button" disabled={news.isFetching}
            onClick={() => void news.refetch()}>다시 시도</button>
        </div>
      )}
      {news.data && (news.data.items.length > 0 ? <PostRow posts={news.data.items} /> : (
        <p className={styles.empty}>아직 소식이 없습니다</p>
      ))}
    </section>
  )
}

// 소식 카드를 가로로 늘어놓고 양옆 화살표로 넘긴다
function PostRow({ posts }: { posts: FollowingPost[] }) {
  const location = useLocation()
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
            <Link className={styles.post} to={`/posts/${post.id}`} state={{ from: location.pathname }}>
              <div className={styles.postHead}>
                <UserIcon className={styles.postAvatar} />
                <div className={styles.postWho}>
                  <span className={styles.postChannel}>{post.channelName}</span>
                  <time className={styles.postDate} dateTime={post.createdAt}>{new Date(post.createdAt).toLocaleString('ko-KR')}</time>
                </div>
              </div>
              <div className={styles.postBody}>
                <p className={styles.postText}>{post.preview}</p>
              </div>
              <div className={styles.postStats}>
                <span className={styles.postStat} aria-label={`좋아요 ${post.likeCount}`}>
                  <HeartIcon className={styles.postStatIcon} />
                  {post.likeCount}
                </span>
                <span className={styles.postStat} aria-label={`댓글 ${post.commentCount}`}>
                  <ChatIcon className={styles.postStatIcon} />
                  {post.commentCount}
                </span>
              </div>
            </Link>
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
