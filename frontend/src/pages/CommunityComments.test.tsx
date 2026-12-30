import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { Link, MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  createPostComment, deletePostComment, editPostComment, fetchFollowingPosts, fetchPost, fetchPostComment,
  fetchPostComments, fetchPosts, type PostItem,
} from '../api/community.ts'
import { ApiError } from '../api/client.ts'
import type { CommentItem, CommentPage, VisibleComment } from '../api/videoComments.ts'
import CommunityComments from './CommunityComments.tsx'
import { PostList } from './CommunityPage.tsx'
import CommunityPostPage from './CommunityPostPage.tsx'
import { FollowingPostsSection } from './FollowingPostsSection.tsx'

vi.mock('../api/community.ts')

const read = vi.mocked(fetchPostComments)
const send = vi.mocked(createPostComment)
const edit = vi.mocked(editPostComment)
const remove = vi.mocked(deletePostComment)
const current = vi.mocked(fetchPostComment)
const detail = vi.mocked(fetchPost)
const retry = '잠시 후 다시 시도해 주세요'
const gone = '삭제된 댓글입니다'
const limited = '이 채널에서 활동이 제한되었습니다'
const timed = '3월 4일 14:06까지 ' + limited
const missing = new ApiError(404, { code: 'COMMUNITY_POST_NOT_FOUND', message: '게시글을 찾을 수 없습니다' })

function row(id = 1, props: Partial<VisibleComment> = {}): VisibleComment {
  return {
    id, nickname: '회원' + id, body: '본문' + id, createdAt: '2026-12-01T00:00:00Z',
    editedAt: null, version: 1, canEdit: true, canDelete: true, hasReplies: false, deleted: false, ...props,
  }
}
function page(items: CommentItem[], nextCursor: string | null = null, canWrite = true,
              restrictionMessage: string | null = null): CommentPage {
  return { items, nextCursor, canWrite, restrictionMessage }
}
function rows(from: number, count = 20) {
  return Array.from({ length: count }, (_, i) => row(from + i))
}
function item(id = 3, commentCount = 1): PostItem {
  return {
    id, channelId: 5, channelName: '하늘', body: '게시글' + id, createdAt: '2026-11-01T00:00:00Z', editedAt: null,
    version: 1, likeCount: 0, commentCount, liked: false, canEdit: false, canDelete: false,
  }
}
function pending<T>() {
  let finish!: (value: T) => void
  const promise = new Promise<T>(resolve => { finish = resolve })
  return { promise, finish }
}

let client: QueryClient
function wrap(children: React.ReactNode, path = '/') {
  client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  client.setQueryData(['me'], { id: 7 })
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[path]}>{children}</MemoryRouter>
    </QueryClientProvider>,
  )
}
function open(memberId: number | null = 7) {
  return wrap(<CommunityComments postId={3} memberId={memberId} />)
}
function openPost(extra: React.ReactNode = null) {
  return wrap(
    <>
      <Link to="/posts/4">다른 글</Link>
      <Routes><Route path="/posts/:id" element={<CommunityPostPage />} /></Routes>
      {extra}
    </>, '/posts/3')
}

function button(name: string) { return screen.getByRole('button', { name }) }
function click(name: string) { fireEvent.click(button(name)) }
function type(name: string, value: string) {
  fireEvent.change(screen.getByRole('textbox', { name }), { target: { value } })
}
function value(name: string) { return (screen.getByRole('textbox', { name }) as HTMLTextAreaElement).value }
function write(body: string) {
  type('댓글 입력', body)
  click('등록')
}
function reply(body: string) {
  click('답글')
  type('답글 입력', body)
  click('답글 등록')
}
function save(body: string) {
  click('수정')
  type('수정 입력', body)
  click('저장')
}
function confirm() {
  fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '삭제' }))
}
function bodies() { return screen.getAllByText(/^본문/, { selector: 'p' }).map(node => node.textContent) }

beforeEach(() => {
  vi.resetAllMocks()
  read.mockResolvedValue(page([row()]))
  send.mockResolvedValue({ id: 99 })
  edit.mockResolvedValue(undefined)
  remove.mockResolvedValue(undefined)
  detail.mockImplementation(async id => item(id))
  vi.mocked(fetchPosts).mockResolvedValue({ items: [], nextCursor: null })
  vi.mocked(fetchFollowingPosts).mockResolvedValue({ items: [] })
})
afterEach(cleanup)

describe('CommunityComments', () => {
  it('should append the remaining root and reply and offer a login link instead of an input when a guest expands and loads more', async () => {
    const roots = [row(20, { hasReplies: true }), ...rows(1, 19).reverse()]
    read.mockImplementation(async (_, { parentId, cursor }) => {
      if (parentId === 20) return cursor === 'reply' ? page([row(41)], null, false) : page(rows(21), 'reply', false)
      return cursor === 'root' ? page([row(0)], null, false) : page(roots, 'root', false)
    })
    open(null)
    await screen.findByText('본문20')
    expect(screen.getByRole('link', { name: '로그인' }).getAttribute('href')).toBe('/login')
    expect(screen.queryByRole('textbox')).toBeNull()
    expect(bodies()).toHaveLength(20)
    click('더보기')
    await screen.findByText('본문0')
    click('답글 보기')
    await screen.findByText('본문40')
    click('더보기')
    await screen.findByText('본문41')
    expect(bodies()).toEqual(['본문20', ...rows(21, 21).map(x => x.body), ...rows(0, 20).reverse().map(x => x.body)])
    expect(screen.queryByRole('button', { name: '더보기' })).toBeNull()
  })

  it('should show the new root first with name time line breaks and literal markup when registration succeeds', async () => {
    const text = '본문<b>새</b>\n둘째'
    read.mockResolvedValueOnce(page([row()])).mockResolvedValue(page([row(99, { body: text }), row()]))
    open()
    await screen.findByText('본문1')
    write(text)
    await waitFor(() => expect(bodies()).toEqual([text, '본문1']))
    expect(document.querySelector('article b')).toBeNull()
    expect(screen.getByText('회원99')).toBeTruthy()
    expect(document.querySelector('time')?.dateTime).toBe('2026-12-01T00:00:00Z')
    expect(send).toHaveBeenCalledWith(3, { body: text }, expect.any(String))
    expect(value('댓글 입력')).toBe('')
  })

  it('should open the target replies and refresh the already expanded range when a reply is posted', async () => {
    const root = page([row(1, { hasReplies: true })])
    read.mockImplementation(async (_, { parentId, cursor }) =>
      !parentId ? root : cursor ? page([row(22)]) : page(rows(2), 'more'))
    open()
    await screen.findByText('본문1')
    click('답글 보기')
    await screen.findByText('본문21')
    click('더보기')
    await screen.findByText('본문22')
    read.mockClear()
    read.mockImplementation(async (_, { parentId, cursor }) =>
      !parentId ? root : cursor ? page([row(22), row(99)]) : page(rows(2), 'more'))
    reply('본문99')
    await screen.findByText('본문99', { selector: 'p' })
    expect(send).toHaveBeenCalledWith(3, { body: '본문99', parentId: 1 }, expect.any(String))
    expect(read.mock.calls.map(([, query]) => [query.parentId, query.cursor])).toEqual([[1, undefined], [1, 'more']])
  })

  it('should offer only permitted actions and hide the comment immediately after confirmation when deletion succeeds', async () => {
    const refresh = pending<CommentPage>()
    read.mockResolvedValueOnce(page([row(1, { canEdit: false }), row(2, { canEdit: false, canDelete: false })]))
      .mockReturnValue(refresh.promise)
    open()
    await screen.findByText('본문1')
    expect(screen.queryByRole('button', { name: '수정' })).toBeNull()
    expect(screen.getAllByRole('button', { name: '삭제' })).toHaveLength(1)
    click('삭제')
    expect(remove).not.toHaveBeenCalled()
    confirm()
    await waitFor(() => expect(screen.queryByText('본문1')).toBeNull())
    expect(screen.queryByText('회원1')).toBeNull()
    expect(screen.getByText('본문2')).toBeTruthy()
    expect(remove).toHaveBeenCalledWith(3, 1)
    await act(async () => refresh.finish(page([])))
  })

  it('should drop the deleted root placeholder when its last visible reply is removed', async () => {
    read.mockResolvedValueOnce(page([{ id: 1, deleted: true, hasReplies: true }]))
      .mockResolvedValueOnce(page([row(2)], null, false)).mockResolvedValue(page([]))
    open()
    await screen.findByText(gone)
    expect(screen.queryByRole('button', { name: '답글' })).toBeNull()
    click('답글 보기')
    await screen.findByText('본문2')
    click('삭제')
    confirm()
    await screen.findByText('아직 댓글이 없습니다')
    expect(screen.queryByText(gone)).toBeNull()
  })

  it('should replace the input and edit buttons with the timed or permanent notice but keep own deletion when the viewer is restricted', async () => {
    for (const notice of [timed, limited]) {
      read.mockResolvedValue(page([row()], null, false, notice))
      open()
      await screen.findByText(notice)
      expect(screen.getByText('본문1')).toBeTruthy()
      expect(screen.queryByRole('textbox')).toBeNull()
      expect(screen.queryByRole('button', { name: '수정' })).toBeNull()
      expect(screen.queryByRole('button', { name: '답글' })).toBeNull()
      expect(button('삭제')).toBeTruthy()
      cleanup()
    }
  })

  it('should show 답글을 등록했습니다 and 더보기 when the new reply is beyond the expanded range', async () => {
    read.mockImplementation(async (_, { parentId, cursor }) =>
      !parentId ? page([row()]) : cursor ? page([row(99)]) : page(rows(2), 'next'))
    open()
    await screen.findByText('본문1')
    reply('본문99')
    await screen.findByText('답글을 등록했습니다')
    expect(screen.queryByText('본문99')).toBeNull()
    click('더보기')
    await screen.findByText('본문99')
  })

  it('should reuse the key only for an uncertain retry and issue a new one when the input changes or a new comment follows success', async () => {
    send.mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce({ id: 9 })
      .mockRejectedValueOnce(new Error('offline')).mockResolvedValue({ id: 10 })
    open()
    await screen.findByText('본문1')
    write('같은 글')
    await screen.findByText(retry)
    click('등록')
    await waitFor(() => expect(value('댓글 입력')).toBe(''))
    write('같은 글')
    await screen.findByText(retry)
    write('바꾼 글')
    await waitFor(() => expect(value('댓글 입력')).toBe(''))
    const keys = send.mock.calls.map(call => call[2])
    expect(keys[0]).toMatch(/^[\da-f]{8}(-[\da-f]{4}){3}-[\da-f]{12}$/)
    expect(keys[1]).toBe(keys[0])
    expect(new Set(keys).size).toBe(3)
  })

  it('should discard the draft and key when the page is left or reloaded after an uncertain result', async () => {
    send.mockRejectedValueOnce(new Error('offline'))
    open()
    await screen.findByText('본문1')
    write('이전 입력')
    await screen.findByText(retry)
    cleanup()
    open()
    await screen.findByText('본문1')
    expect(value('댓글 입력')).toBe('')
    write('이전 입력')
    await waitFor(() => expect(send).toHaveBeenCalledTimes(2))
    expect(send.mock.calls[1][2]).not.toBe(send.mock.calls[0][2])
  })

  it('should keep a confirmed deletion hidden when an older list response arrives late', async () => {
    const late = pending<CommentPage>()
    read.mockResolvedValueOnce(page([row()], 'next')).mockReturnValueOnce(late.promise).mockResolvedValue(page([]))
    open()
    await screen.findByText('본문1')
    click('더보기')
    await waitFor(() => expect(read).toHaveBeenCalledTimes(2))
    click('삭제')
    confirm()
    await screen.findByText('아직 댓글이 없습니다')
    await act(async () => late.finish(page([row()])))
    expect(screen.queryByText('본문1')).toBeNull()
    expect(screen.queryByText('회원1')).toBeNull()
  })

  it('should show the returned reason beside the retained input when text is rejected on create or edit', async () => {
    const message = '500자까지 입력할 수 있습니다'
    const long = '가'.repeat(501)
    send.mockRejectedValueOnce(new ApiError(400, { code: 'INVALID_INPUT', message }))
    edit.mockRejectedValueOnce(new ApiError(400, { code: 'INVALID_INPUT', message }))
    open()
    await screen.findByText('본문1')
    write(long)
    await screen.findByText(message)
    expect(value('댓글 입력')).toBe(long)
    save(long)
    await waitFor(() => expect(screen.getAllByText(message)).toHaveLength(2))
    expect(value('수정 입력')).toBe(long)
  })

  it('should keep the refused reply text above the list and mask the root when the parent was deleted during submission', async () => {
    const message = '삭제된 댓글에는 답글을 쓸 수 없습니다'
    send.mockRejectedValueOnce(new ApiError(409, { code: 'COMMUNITY_COMMENT_PARENT_DELETED', message }))
    read.mockResolvedValueOnce(page([row(1, { hasReplies: true })]))
      .mockResolvedValue(page([{ id: 1, deleted: true, hasReplies: true }]))
    open()
    await screen.findByText('본문1')
    reply('남은 입력')
    const placeholder = await screen.findByText(gone)
    const kept = screen.getByRole('textbox', { name: '보내지 못한 답글' }) as HTMLTextAreaElement
    expect(kept.value).toBe('남은 입력')
    expect(screen.getByText(message)).toBeTruthy()
    expect(kept.compareDocumentPosition(placeholder) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(screen.queryByText('본문1')).toBeNull()
    expect(screen.queryByText('회원1')).toBeNull()
    expect(send).toHaveBeenCalledTimes(1)
  })

  it('should show the latest text with the draft and save it with the latest version when an edit conflicts', async () => {
    const message = '다른 창에서 수정했습니다. 최신 댓글을 확인해 주세요'
    edit.mockRejectedValueOnce(new ApiError(409, { code: 'COMMUNITY_COMMENT_CONFLICT', message }))
    current.mockResolvedValue(row(1, { body: '다른 창', version: 2 }))
    open()
    await screen.findByText('본문1')
    save('내 입력')
    await screen.findByText('다른 창')
    expect(current).toHaveBeenCalledWith(3, 1)
    expect(screen.getByText(message)).toBeTruthy()
    expect(value('수정 입력')).toBe('내 입력')
    click('저장')
    await waitFor(() => expect(edit).toHaveBeenLastCalledWith(3, 1, { body: '내 입력', version: 2 }))
  })

  it('should keep loaded comments and drafts and retry in place when a list page or save fails', async () => {
    read.mockResolvedValueOnce(page([row()], 'next')).mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValue(page([row(2)]))
    send.mockRejectedValueOnce(new ApiError(503, { code: 'SERVICE_UNAVAILABLE', message: retry }))
    open()
    await screen.findByText('본문1')
    type('댓글 입력', '남길 글')
    click('더보기')
    fireEvent.click(await screen.findByRole('button', { name: '다시 시도' }))
    await screen.findByText('본문2')
    expect(read).toHaveBeenLastCalledWith(3, { parentId: undefined, cursor: 'next' }, expect.anything())
    click('등록')
    await screen.findByText(retry)
    expect(value('댓글 입력')).toBe('남길 글')
    expect(bodies()).toEqual(['본문1', '본문2'])
  })

  it('should show 아직 댓글이 없습니다 only for an empty list and offer retry when the first read fails', async () => {
    read.mockRejectedValueOnce(new Error('offline')).mockResolvedValue(page([]))
    open()
    const again = await screen.findByRole('button', { name: '다시 시도' })
    expect(screen.queryByText('아직 댓글이 없습니다')).toBeNull()
    fireEvent.click(again)
    await screen.findByText('아직 댓글이 없습니다')
    expect(screen.queryByRole('button', { name: '다시 시도' })).toBeNull()
  })
})

describe('CommunityPostPage', () => {
  it('should show the new comment count and ignore older list detail and news responses when a comment is registered or deleted', async () => {
    let count = 1
    let gate: Promise<void> | undefined
    const answer = async <T,>(make: (count: number) => T) => {
      const seen = count
      await gate
      return make(seen)
    }
    detail.mockImplementation(() => answer(n => item(3, n)))
    vi.mocked(fetchPosts).mockImplementation(() => answer(n => ({ items: [item(3, n)], nextCursor: null })))
    vi.mocked(fetchFollowingPosts).mockImplementation(() => answer(n => ({ items: [{ ...item(3, n), preview: '소식' }] })))
    openPost(<><PostList channelId={5} memberId={7} manage={false} /><FollowingPostsSection memberId={7} /></>)
    const shown = (n: number) => {
      expect(screen.getAllByText('댓글 ' + n)).toHaveLength(2)
      expect(screen.getByLabelText('댓글 ' + n)).toBeTruthy()
    }
    await screen.findByText('본문1')
    await waitFor(() => shown(1))
    for (const [change, expected] of [
      [() => write('새 댓글'), 2],
      [() => { click('삭제'); confirm() }, 1],
    ] as const) {
      const old = pending<void>()
      gate = old.promise
      vi.mocked(fetchFollowingPosts).mockClear()
      void client.invalidateQueries({ queryKey: ['community'] })
      await waitFor(() => expect(fetchFollowingPosts).toHaveBeenCalled())
      gate = undefined
      count = expected
      change()
      await waitFor(() => shown(expected))
      await act(async () => old.finish())
      shown(expected)
    }
  })

  it('should discard comments drafts and late responses when the account or post changes', async () => {
    const late = pending<CommentPage>()
    read.mockResolvedValueOnce(page([row()], 'next')).mockReturnValueOnce(late.promise)
      .mockResolvedValueOnce(page([row(2)])).mockResolvedValue(page([row(3)]))
    openPost()
    await screen.findByText('본문1')
    type('댓글 입력', '이전 입력')
    click('더보기')
    await waitFor(() => expect(read).toHaveBeenCalledTimes(2))
    fireEvent.click(screen.getByRole('link', { name: '다른 글' }))
    await screen.findByText('본문2')
    await act(async () => late.finish(page([row(4)])))
    expect(screen.queryByText('본문1')).toBeNull()
    expect(screen.queryByText('본문4')).toBeNull()
    expect(value('댓글 입력')).toBe('')
    type('댓글 입력', '이전 계정')
    act(() => { client.setQueryData(['me'], { id: 8 }) })
    await screen.findByText('본문3')
    expect(screen.queryByText('본문2')).toBeNull()
    expect(value('댓글 입력')).toBe('')
    expect(read.mock.calls.map(call => call[0])).toEqual([3, 3, 4, 4])
  })

  it('should clear comments and drafts and show the deleted post notice when a comment request reports the post is gone', async () => {
    openPost()
    await screen.findByText('본문1')
    send.mockRejectedValue(missing)
    detail.mockRejectedValue(missing)
    write('보낼 글')
    await screen.findByText('삭제된 게시글입니다')
    await waitFor(() => expect(screen.queryByText('게시글3')).toBeNull())
    expect(screen.queryByText('본문1')).toBeNull()
    expect(screen.queryByDisplayValue('보낼 글')).toBeNull()
    expect(screen.getByRole('link', { name: '홈으로' })).toBeTruthy()
  })
})

describe('CommunityPostPage', () => {
  it('should clear the post body when a comment request reports the post is gone and the detail reload fails with 503', async () => {
    openPost()
    await screen.findByText('본문1')
    expect(screen.getByText('게시글3')).toBeTruthy()
    send.mockRejectedValue(missing)
    detail.mockRejectedValue(new ApiError(503, { message: retry }))
    write('보낼 글')
    await waitFor(() => expect(detail).toHaveBeenCalledTimes(2))
    await waitFor(() => expect(client.isFetching()).toBe(0))
    expect(await screen.findByText('삭제된 게시글입니다')).toBeTruthy()
    expect(screen.queryByText('게시글3')).toBeNull()
  })
})
