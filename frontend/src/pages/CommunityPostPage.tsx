import { useQuery } from '@tanstack/react-query'
import { Link, useLocation, useParams } from 'react-router'
import { fetchPost } from '../api/community.ts'
import { ApiError, errorMessage } from '../api/client.ts'
import { fetchMe } from '../api/members.ts'
import CommunityComments from './CommunityComments.tsx'
import { PostCard } from './CommunityPage.tsx'
import styles from './CommunityPage.module.css'

export default function CommunityPostPage() {
  const me = useQuery({ queryKey: ['me'], queryFn: fetchMe, enabled: false })
  const memberId = me.data?.id ?? null
  const id = Number(useParams().id)
  const from = useLocation().state?.from
  const post = useQuery({
    queryKey: ['community', 'detail', memberId, id],
    queryFn: ({ signal }) => fetchPost(id, signal),
    refetchOnMount: 'always',
    retry: false,
    gcTime: 0,
  })
  const deleted = post.data === null || (post.error instanceof ApiError && post.error.status === 404)
  return (
    <section className={styles.community}>
      <h1>커뮤니티</h1>
      {post.isPending && <p>불러오는 중입니다</p>}
      {deleted ? <p>삭제된 게시글입니다</p> : (
        <>
          {post.data && <PostCard key={`${memberId}:${id}`} post={post.data} memberId={memberId} manage={false} detail />}
          {post.data && <CommunityComments postId={id} memberId={memberId} />}
          {post.isError && (
            <div role="alert">
              {errorMessage(post.error)}
              <button type="button" onClick={() => void post.refetch()}>다시 시도</button>
            </div>
          )}
        </>
      )}
      {from ? <Link to={from}>목록으로</Link> : <Link to="/">홈으로</Link>}
    </section>
  )
}
