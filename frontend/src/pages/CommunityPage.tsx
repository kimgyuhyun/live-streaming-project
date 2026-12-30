import { useInfiniteQuery, useMutation, useQuery, useQueryClient, type InfiniteData, type QueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useLocation, useNavigate, useParams } from 'react-router'
import {
  createPost, deletePost, editPost, fetchPost, fetchPosts, likePost, unlikePost, type PostItem, type PostPage,
} from '../api/community.ts'
import { ApiError, errorMessage } from '../api/client.ts'
import { fetchMe } from '../api/members.ts'
import ConfirmModal from '../components/ConfirmModal.tsx'
import form from '../styles/form.module.css'
import styles from './CommunityPage.module.css'

function useViewerId() {
  const me = useQuery({ queryKey: ['me'], queryFn: fetchMe, enabled: false })
  return me.data?.id ?? null
}

export default function CommunityPage() {
  const channelId = Number(useParams().channelId)
  const memberId = useViewerId()
  return (
    <section className={styles.community}>
      <h1>커뮤니티</h1>
      <Link to={`/channels/${channelId}`}>채널로</Link>
      <PostList key={`${memberId}:${channelId}`} channelId={channelId} memberId={memberId} manage={false} />
    </section>
  )
}

export async function refresh(client: QueryClient, deletedId?: number) {
  const queryKey = ['community']
  await client.cancelQueries({ queryKey })
  client.removeQueries({ queryKey, type: 'inactive' })
  if (deletedId !== undefined) {
    client.setQueriesData<PostItem | null>({
      queryKey: ['community', 'detail'],
      predicate: (query) => query.queryKey[3] === deletedId,
    }, null)
    client.setQueriesData<InfiniteData<PostPage>>({ queryKey: ['community', 'list'] }, (list) => list && ({
      ...list,
      pages: list.pages.map((page) => ({
        ...page,
        items: page.items.filter((item) => item.id !== deletedId),
      })),
    }))
  }
  await client.invalidateQueries({ queryKey })
}

export function PostList({ channelId, memberId, manage }: {
  channelId: number
  memberId: number | null
  manage: boolean
}) {
  const client = useQueryClient()
  const list = useInfiniteQuery({
    queryKey: ['community', 'list', memberId, channelId],
    queryFn: ({ pageParam, signal }) => fetchPosts(channelId, pageParam, signal),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor,
    gcTime: 0,
    refetchOnMount: 'always',
    retry: false,
  })
  const items = list.data?.pages.flatMap((page) => page.items)
  return (
    <div className={styles.community}>
      {manage && <PostEditor onSaved={() => void refresh(client)} />}
      {list.isPending && <p>불러오는 중입니다</p>}
      {items?.map((post) => (
        <PostCard key={post.id} post={post} memberId={memberId} manage={manage} />
      ))}
      {list.isError ? (
        <div role="alert">
          {errorMessage(list.error)}
          <button type="button" disabled={list.isFetching}
            onClick={() => void (list.isFetchNextPageError ? list.fetchNextPage() : list.refetch())}>다시 시도</button>
        </div>
      ) : items?.length === 0 ? <p>아직 게시글이 없습니다</p> : list.hasNextPage && (
        <button type="button" disabled={list.isFetching} onClick={() => void list.fetchNextPage()}>더 보기</button>
      )}
    </div>
  )
}

export function PostCard({ post, memberId, manage, detail = false }: {
  post: PostItem
  memberId: number | null
  manage: boolean
  detail?: boolean
}) {
  const location = useLocation()
  const client = useQueryClient()
  const [editing, setEditing] = useState<PostItem>()
  const [confirming, setConfirming] = useState(false)
  const remove = useMutation({
    mutationFn: () => deletePost(post.id),
    onSuccess: () => refresh(client, post.id),
    onError: (error) => {
      if (error instanceof ApiError && error.status === 404) return refresh(client, post.id)
    },
  })
  const content = <p className={styles.body}>{post.body}</p>
  return (
    <article className={styles.post}>
      <header className={styles.meta}>
        <Link to={`/channels/${post.channelId}/community`}>{post.channelName}</Link>
        <time dateTime={post.createdAt}>{new Date(post.createdAt).toLocaleString('ko-KR')}</time>
        {post.editedAt && <span>수정됨</span>}
      </header>
      {editing ? (
        <PostEditor post={editing} onCancel={() => setEditing(undefined)} onSaved={() => {
          setEditing(undefined)
          void refresh(client)
        }} />
      ) : detail ? content : (
        <Link to={`/posts/${post.id}`} state={{ from: manage ? '/me?tab=커뮤니티' : location.pathname }}>{content}</Link>
      )}
      <div className={styles.actions}>
        <PostLikeButton post={post} memberId={memberId} />
        <span>댓글 {post.commentCount}</span>
        {manage && post.canEdit && !editing && (
          <button type="button" disabled={remove.isPending} onClick={() => setEditing(post)}>수정</button>
        )}
        {manage && post.canDelete && !editing && (
          <button type="button" disabled={remove.isPending} onClick={() => setConfirming(true)}>삭제</button>
        )}
      </div>
      {remove.isError && <p role="alert">{errorMessage(remove.error)}</p>}
      {confirming && (
        <ConfirmModal title="게시글 삭제" confirmLabel="삭제 확인" onClose={() => setConfirming(false)}
          onConfirm={() => { setConfirming(false); remove.mutate() }}>
          <p>게시글과 좋아요, 댓글이 모두 영구 삭제됩니다. 삭제하시겠습니까?</p>
        </ConfirmModal>
      )}
    </article>
  )
}

export function PostEditor({ post, onSaved, onCancel }: {
  post?: PostItem
  onSaved: () => void
  onCancel?: () => void
}) {
  const [body, setBody] = useState(post?.body ?? '')
  const [requestKey, setRequestKey] = useState<string>()
  const [invalid, setInvalid] = useState(false)
  const client = useQueryClient()
  const memberId = useViewerId()
  const save = useMutation({
    mutationFn: async (version?: number) => {
      if (post) {
        await editPost(post.id, { body, version: version ?? post.version })
      } else {
        const key = requestKey ?? crypto.randomUUID()
        setRequestKey(key)
        await createPost(body, key)
      }
    },
    onSuccess: () => {
      setRequestKey(undefined)
      setBody('')
      onSaved()
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status < 500) setRequestKey(undefined)
      if (error instanceof ApiError && error.status === 404) return refresh(client)
    },
  })
  const conflict = post && save.error instanceof ApiError && save.error.status === 409
  const latest = useQuery({
    queryKey: ['community', 'conflict', memberId, post?.id],
    queryFn: ({ signal }) => fetchPost(post!.id, signal),
    enabled: !!conflict,
    retry: false,
    gcTime: 0,
  })
  function submit() {
    const text = body.trim().replace(/\r\n?/g, '\n')
    if (!text || Array.from(new Intl.Segmenter('ko').segment(text)).length > 2000) {
      setInvalid(true)
      return
    }
    save.mutate(conflict ? latest.data?.version : post?.version)
  }
  return (
    <div className={styles.editor}>
      {conflict && (latest.data ? (
        <div>
          <p>다른 창에서 수정한 내용</p>
          <p className={styles.body}>{latest.data.body}</p>
        </div>
      ) : latest.isError ? (
        <button type="button" onClick={() => void latest.refetch()}>다시 시도</button>
      ) : <p>불러오는 중입니다</p>)}
      <textarea className={form.input} aria-label={post ? '게시글 수정' : '새 게시글'}
        placeholder="채널 소식을 전해 보세요" rows={4} value={body} disabled={save.isPending}
        onChange={(event) => {
          setBody(event.target.value)
          setRequestKey(undefined)
          setInvalid(false)
          if (!conflict) save.reset()
        }} />
      {invalid && <p role="alert" className={form.error}>내용을 1~2,000자로 입력해 주세요</p>}
      {save.isError && !invalid && <p role="alert" className={form.error}>{errorMessage(save.error)}</p>}
      <div className={styles.actions}>
        <button className={form.button} type="button" disabled={save.isPending || (!!conflict && !latest.data)}
          onClick={submit}>{conflict ? '내 수정으로 저장' : post ? '저장' : '등록'}</button>
        {onCancel && <button type="button" disabled={save.isPending} onClick={onCancel}>취소</button>}
      </div>
    </div>
  )
}

export function PostLikeButton({ post, memberId }: { post: PostItem; memberId: number | null }) {
  const navigate = useNavigate()
  const client = useQueryClient()
  const reaction = useMutation({
    mutationFn: () => post.liked ? unlikePost(post.id) : likePost(post.id),
    onSuccess: () => refresh(client),
    onError: (error) => {
      if (error instanceof ApiError && error.status === 401) navigate('/login')
      if (error instanceof ApiError && error.status === 404) return refresh(client)
    },
  })
  return (
    <>
      <button type="button" aria-pressed={post.liked} disabled={reaction.isPending}
        onClick={() => memberId === null ? navigate('/login') : reaction.mutate()}>
        좋아요 {post.likeCount}
      </button>
      {reaction.isError && <span role="alert" className={form.error}>{errorMessage(reaction.error)}</span>}
    </>
  )
}
