import { useInfiniteQuery, useQueryClient, type InfiniteData } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { ApiError, errorMessage } from '../api/client.ts'
import type { CommentItem, CommentPage, VisibleComment } from '../api/videoComments.ts'
import form from '../styles/form.module.css'
import styles from './Comments.module.css'
import ConfirmModal from './ConfirmModal.tsx'

export type CommentSource = {
  queryKey: readonly [string, number]
  list: (query: { parentId?: number; cursor?: string }, signal?: AbortSignal) => Promise<CommentPage>
  get: (commentId: number) => Promise<VisibleComment>
  create: (input: { body: string; parentId?: number }, requestKey: string) => Promise<{ id: number }>
  edit: (commentId: number, input: { body: string; version: number }) => Promise<void>
  remove: (commentId: number) => Promise<void>
  codes: { gone: string; notFound: string; parentDeleted: string; conflict: string; closed?: string }
  goneMessage: string
  onGone?: () => void
  onCountChange?: () => void
}

type Props = { source: CommentSource; memberId?: number }
type Notice = { message: string; draft?: string }
type Draft = { body: string; key?: string }
type Access = { order: number; restriction: string | null; canWrite: boolean }
type Scope = Props & {
  close: () => void
  notify: (notice: Notice) => void
  access: Access
  observe: (order: number, page: CommentPage, parentId?: number) => void
  nextRead: () => number
  replyReads: Map<number, number>
  drafts: Map<number | undefined, Draft>
}
type Pages = InfiniteData<CommentPage, string | undefined>

function code(error: unknown) {
  if (error instanceof ApiError && error.body && typeof error.body === 'object' && 'code' in error.body) {
    return error.body.code
  }
}

function useComments(scope: Scope, parentId?: number) {
  const { source, memberId } = scope
  const client = useQueryClient()
  const rootKey = [...source.queryKey, memberId]
  const queryKey = [...rootKey, parentId]

  function reconcileReplies(item: CommentItem, order: number) {
    if (item.hasReplies || (scope.replyReads.get(item.id) ?? 0) > order) return
    void client.resetQueries({ queryKey: [...rootKey, item.id], exact: true })
  }

  const query = useInfiniteQuery({
    queryKey,
    initialPageParam: undefined as string | undefined,
    queryFn: async ({ pageParam, signal }) => {
      try {
        const order = scope.nextRead()
        if (parentId !== undefined) scope.replyReads.set(parentId, order)
        const page = await source.list({ parentId, cursor: pageParam }, signal)
        if (signal.aborted) return page
        scope.observe(order, page, parentId)
        if (parentId === undefined) {
          for (const item of page.items) reconcileReplies(item, order)
        }
        return page
      } catch (error) {
        if (!signal.aborted && code(error) === source.codes.gone) scope.close()
        throw error
      }
    },
    getNextPageParam: page => page.nextCursor ?? undefined,
    enabled: parentId === undefined,
    retry: false,
    gcTime: 0,
    refetchOnWindowFocus: false,
  })

  async function refresh() {
    await client.cancelQueries({ queryKey, exact: true })
    return (await query.refetch()).data
  }

  async function refreshRoots(deletedId?: number) {
    const roots = [...rootKey, undefined]
    await client.cancelQueries({ queryKey: roots, exact: true })
    if (deletedId !== undefined) updateCachedPost(roots, deletedId)
    await client.refetchQueries({ queryKey: roots, exact: true })
  }

  function updateCachedPost(key: typeof queryKey, id: number, latest?: VisibleComment) {
    return client.setQueryData<Pages>(key, previous => previous && ({
      ...previous,
      pages: previous.pages.map(page => ({
        ...page,
        items: page.items.flatMap((item): CommentItem[] => {
          if (item.id !== id || item.deleted) return [item]
          if (latest) return [item.version > latest.version ? item : latest]
          return item.hasReplies ? [{ id, deleted: true, hasReplies: true }] : []
        }),
      })),
    }))
  }

  async function change(id: number, lookup?: { latest: VisibleComment; order: number }) {
    await client.cancelQueries({ queryKey, exact: true })
    const updated = updateCachedPost(queryKey, id, lookup?.latest)
    if (lookup) {
      const saved = updated?.pages.flatMap(page => page.items).find(item => item.id === id)
      if (parentId === undefined && saved && !saved.deleted && saved.version === lookup.latest.version) {
        reconcileReplies(saved, lookup.order)
      }
      return saved && !saved.deleted ? saved.version : lookup.latest.version
    }
    await refresh()
    if (parentId !== undefined) await refreshRoots()
  }

  async function failure(error: unknown, draft?: string) {
    const reason = code(error)
    if (reason === source.codes.gone) scope.close()
    else if (reason === source.codes.parentDeleted || reason === 'CHANNEL_RESTRICTED'
      || (reason !== undefined && reason === source.codes.closed)) {
      const parentDeleted = reason === source.codes.parentDeleted
      if (parentDeleted) source.onCountChange?.()
      scope.notify({ message: errorMessage(error), draft: parentDeleted ? draft : undefined })
      await refreshRoots(parentDeleted ? parentId : undefined)
      if (parentId !== undefined && query.data) await refresh()
    } else {
      return errorMessage(error)
    }
  }

  return { scope, parentId, query, refresh, change, failure }
}

type List = ReturnType<typeof useComments>

export default function Comments(props: Props) {
  return <Section key={`${props.source.queryKey.join(':')}:${props.memberId}`} {...props} />
}

function Section(props: Props) {
  const [closed, setClosed] = useState(false)
  const [notices, setNotices] = useState<Notice[]>([])
  const [access, setAccess] = useState<Access>({ order: 0, restriction: null, canWrite: false })
  const [nextRead] = useState(() => {
    let order = 0
    return () => ++order
  })
  const [replyReads] = useState(() => new Map<number, number>())
  function observe(order: number, page: CommentPage, parentId?: number) {
    // 삭제된 원댓글의 답글 작성 금지는 대상 전체의 제한이 아니다.
    if (parentId !== undefined && !page.canWrite && !page.restrictionMessage) return
    setAccess(previous => previous.order > order ? previous
      : { order, restriction: page.restrictionMessage, canWrite: page.canWrite })
  }
  const [drafts] = useState(() => new Map<number | undefined, Draft>())
  function notify(notice: Notice) {
    setNotices(previous => [...previous.filter(item => item.draft !== undefined), notice])
  }
  function close() {
    setClosed(true)
    props.source.onGone?.()
  }
  const list = useComments({ ...props, close, notify, access, observe, nextRead, replyReads, drafts })
  const first = list.query.data?.pages[0]
  if (closed) return <p role="alert">{props.source.goneMessage}</p>
  return (
    <section className={styles.section} aria-label="댓글">
      <h2>댓글</h2>
      {notices.map((notice, index) => (
        <div key={index} role="alert" className={styles.notice}>
          {notice.message}
          {notice.draft !== undefined && <textarea aria-label="보내지 못한 답글" className={form.input} readOnly value={notice.draft} />}
          <button type="button" onClick={() => setNotices(items => items.filter(item => item !== notice))}>닫기</button>
        </div>
      ))}
      {!props.memberId ? <Link to="/login">로그인</Link>
        : access.restriction ? <p>{access.restriction}</p>
        : access.canWrite && <Composer list={list} />}
      {first?.items.length === 0 && <p>아직 댓글이 없습니다</p>}
      <Rows list={list} />
    </section>
  )
}

function Rows({ list }: { list: List }) {
  const { query, parentId } = list
  return (
    <>
      {query.data?.pages.flatMap(page => page.items).map(item =>
        parentId === undefined ? <Thread key={item.id} item={item} list={list} />
          : !item.deleted && <Post key={item.id} item={item} list={list} />)}
      {query.isError ? (
        <div role="alert">
          <p className={form.error}>{errorMessage(query.error)}</p>
          <button type="button" disabled={query.isFetching}
            onClick={() => query.isFetchNextPageError ? query.fetchNextPage() : query.refetch()}>다시 시도</button>
        </div>
      ) : query.hasNextPage && (
        <button type="button" disabled={query.isFetching} onClick={() => query.fetchNextPage()}>더보기</button>
      )}
    </>
  )
}

function Thread({ item, list }: { item: CommentItem; list: List }) {
  const replies = useComments(list.scope, item.id)
  const [writing, setWriting] = useState(false)
  const [expanded, setExpanded] = useState(false)
  const [registered, setRegistered] = useState<number>()
  const canReply = !item.deleted && list.scope.access.canWrite && replies.query.data?.pages[0].canWrite !== false
  const outside = registered !== undefined && !replies.query.data?.pages.some(
    page => page.items.some(reply => reply.id === registered))
  return (
    <div className={styles.thread}>
      {item.deleted ? <p>삭제된 댓글입니다</p> : <Post item={item} list={list} />}
      <div className={styles.actions}>
        {canReply && !writing && <button type="button" onClick={() => setWriting(true)}>답글</button>}
        {(item.hasReplies || replies.query.data?.pages[0].items.length) && (
          <button type="button" aria-expanded={expanded} onClick={() => {
            if (!expanded) void replies.refresh()
            setExpanded(!expanded)
          }}>{expanded ? '답글 접기' : '답글 보기'}</button>
        )}
      </div>
      {canReply && writing && (
        <Composer list={replies} cancel={() => setWriting(false)} posted={id => {
          setRegistered(id)
          setWriting(false)
          setExpanded(true)
        }} />
      )}
      {expanded && (item.hasReplies || replies.query.data || replies.query.isError) && (
        <div className={styles.replies}>
          {outside && replies.query.hasNextPage && <p role="status">답글을 등록했습니다</p>}
          <Rows list={replies} />
        </div>
      )}
    </div>
  )
}

function Composer({ list, cancel, posted }: { list: List; cancel?: () => void; posted?: (id: number) => void }) {
  const { parentId, scope } = list
  const [draft, setDraft] = useState(() => scope.drafts.get(parentId)?.body ?? '')
  const [error, setError] = useState<string>()
  const [busy, setBusy] = useState(false)

  async function submit() {
    if (busy) return
    setBusy(true)
    setError(undefined)
    const key = scope.drafts.get(parentId)?.key ?? crypto.randomUUID()
    scope.drafts.set(parentId, { body: draft, key })
    try {
      const { id } = await scope.source.create({ body: draft, parentId }, key)
      scope.source.onCountChange?.()
      if (scope.drafts.get(parentId)?.key !== key) return
      setDraft('')
      scope.drafts.delete(parentId)
      await list.refresh()
      posted?.(id)
    } catch (cause) {
      if (scope.drafts.get(parentId)?.key !== key) return
      if (code(cause) === scope.source.codes.parentDeleted) scope.drafts.delete(parentId)
      else if (cause instanceof ApiError && cause.status < 500) scope.drafts.set(parentId, { body: draft })
      setError(await list.failure(cause, draft))
    } finally {
      setBusy(false)
    }
  }

  return (
    <form className={styles.composer} onSubmit={event => { event.preventDefault(); void submit() }}>
      <textarea className={form.input} aria-label={parentId ? '답글 입력' : '댓글 입력'}
        placeholder={parentId ? '답글을 입력해 주세요' : '댓글을 입력해 주세요'} value={draft} disabled={busy}
        onChange={event => {
          setDraft(event.target.value)
          scope.drafts.set(parentId, { body: event.target.value })
          setError(undefined)
        }} />
      {error && <p role="alert" className={form.error}>{error}</p>}
      <div className={styles.actions}>
        {cancel && <button type="button" disabled={busy} onClick={() => {
          scope.drafts.delete(parentId)
          cancel()
        }}>취소</button>}
        <button className={form.button} disabled={busy}>{parentId ? '답글 등록' : '등록'}</button>
      </div>
    </form>
  )
}

function Post({ item, list }: { item: VisibleComment; list: List }) {
  const [editing, setEditing] = useState<{ body: string; version: number }>()
  const [confirm, setConfirm] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string>()
  const { id } = item
  const { source } = list.scope
  const canEdit = item.canEdit && list.scope.access.canWrite

  async function denied(cause: unknown) {
    if (code(cause) === source.codes.notFound) {
      source.onCountChange?.()
      await list.change(id)
    } else setError(await list.failure(cause))
  }

  async function save() {
    if (!editing || busy) return
    setBusy(true)
    setError(undefined)
    try {
      await source.edit(id, editing)
      setEditing(undefined)
      await list.refresh()
    } catch (cause) {
      if (code(cause) === source.codes.conflict) {
        try {
          const order = list.scope.nextRead()
          const latest = await source.get(id)
          const version = await list.change(id, { latest, order })
          setEditing({ body: editing.body, version: version ?? latest.version })
          setError(errorMessage(cause))
        } catch (lookup) {
          await denied(lookup)
        }
      } else await denied(cause)
    } finally {
      setBusy(false)
    }
  }

  async function remove() {
    setBusy(true)
    setConfirm(false)
    try {
      await source.remove(id)
      source.onCountChange?.()
      await list.change(id)
    } catch (cause) {
      await denied(cause)
    } finally {
      setBusy(false)
    }
  }

  return (
    <article className={styles.post}>
      <header className={styles.actions}>
        <strong>{item.nickname}</strong>
        <time dateTime={item.createdAt}>{new Date(item.createdAt).toLocaleString('ko-KR')}</time>
        {item.editedAt && <span>수정됨</span>}
      </header>
      <p className={styles.text}>{item.body}</p>
      {error && <p className={form.error} role="alert">{error}</p>}
      {canEdit && editing ? (
        <form className={styles.composer} onSubmit={event => { event.preventDefault(); void save() }}>
          <textarea aria-label="수정 입력" value={editing.body} className={form.input} disabled={busy}
            onChange={event => setEditing({ ...editing, body: event.target.value })} />
          <div className={styles.actions}>
            <button type="button" disabled={busy} onClick={() => { setEditing(undefined); setError(undefined) }}>취소</button>
            <button className={form.button} disabled={busy}>저장</button>
          </div>
        </form>
      ) : (
        <div className={styles.actions}>
          {canEdit && <button type="button" disabled={busy}
            onClick={() => setEditing({ body: item.body, version: item.version })}>수정</button>}
          {item.canDelete && <button type="button" disabled={busy} onClick={() => setConfirm(true)}>삭제</button>}
        </div>
      )}
      {confirm && <ConfirmModal title="댓글 삭제" confirmLabel="삭제" onConfirm={remove}
        onClose={() => setConfirm(false)}>이 글을 삭제하시겠습니까?</ConfirmModal>}
    </article>
  )
}
