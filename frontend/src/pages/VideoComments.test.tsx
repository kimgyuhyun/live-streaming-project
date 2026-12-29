import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client.ts'
import { fetchReplayChat } from '../api/replayChat.ts'
import { fetchVideo } from '../api/videos.ts'
import {
  createComment, deleteComment, editComment, fetchComment, fetchComments,
  type CommentItem, type CommentPage, type VisibleComment,
} from '../api/videoComments.ts'
import VideoComments from './VideoComments.tsx'
import VideoPage from './VideoPage.tsx'

vi.mock('../api/videos.ts')
vi.mock('../api/videoComments.ts')
vi.mock('../api/replayChat.ts')
vi.mock('./FollowButton.tsx', () => ({ default: () => null }))

const read = vi.mocked(fetchComments)
const send = vi.mocked(createComment)
const edit = vi.mocked(editComment)
const remove = vi.mocked(deleteComment)
const current = vi.mocked(fetchComment)
const retry = '잠시 후 다시 시도해 주세요'
const gone = '삭제된 댓글입니다'
const deleted = { id: 1, deleted: true, hasReplies: true } as const
const limited = '이 채널에서 활동이 제한되었습니다'
const timed = '3월 4일 14:06까지 ' + limited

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

function pending<T>() {
  let finish!: (value: T) => void
  const promise = new Promise<T>(resolve => { finish = resolve })
  return { promise, finish }
}

function open(video = false, member?: number) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  if (member) client.setQueryData(['me'], { id: member })
  const view = (videoId = 12, memberId = 7) => (
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={['/videos/12']}>
        {video
          ? <Routes><Route path="/videos/:videoId" element={<VideoPage />} /></Routes>
          : <VideoComments videoId={videoId} memberId={memberId} />}
      </MemoryRouter>
    </QueryClientProvider>
  )
  const rendered = render(view())
  return (videoId: number, memberId: number) => rendered.rerender(view(videoId, memberId))
}

function button(name: string) { return screen.getByRole('button', { name }) }
function click(name: string) { fireEvent.click(button(name)) }
function type(name: string, value: string) {
  fireEvent.change(screen.getByRole('textbox', { name }), { target: { value } })
}
function post(body: string) {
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
function detail(kind: 'UPLOAD' | 'REPLAY') {
  vi.mocked(fetchVideo).mockResolvedValue({
    video: {
      id: 12, title: '영상', kind, channel: { id: 9, name: '채널명', profileImage: null },
      imageName: null, tags: [], durationSeconds: 120, views: 0, partial: false, liveViewers: null, publishedAt: null,
    },
    category: null, playbackUrl: '/video.mp4', expiresAt: '2027-01-01T00:00:00Z', resumeSeconds: 0,
  })
}

beforeEach(() => {
  detail('REPLAY')
  vi.mocked(fetchReplayChat).mockResolvedValue({
    items: [{ id: 'c1', atMs: 1000, type: 'CHAT', nickname: '시청자', text: '채팅글', badge: null, amount: null }],
    untilMs: 60000, hasAny: true,
  })
  read.mockResolvedValue(page([row()]))
  send.mockResolvedValue({ id: 99 })
  edit.mockResolvedValue(undefined)
  remove.mockResolvedValue(undefined)
})
afterEach(() => {
  cleanup()
  vi.resetAllMocks()
})

describe('VideoPage', () => {
  it('should show twenty then one root and reply below the channel with a login link when a guest expands each public replay and upload list', async () => {
    for (const kind of ['REPLAY', 'UPLOAD'] as const) {
      detail(kind)
      const roots = [row(20, { hasReplies: true }), ...rows(1, 19).reverse()]
      read.mockImplementation(async (_, { parentId, cursor }) => {
        if (parentId === 20) return cursor === 'reply' ? page([row(41)], null, false) : page(rows(21), 'reply', false)
        return cursor === 'root' ? page([row(0)], null, false) : page(roots, 'root', false)
      })
      open(true)
      const first = await screen.findByText('본문20')
      expect(screen.getByText('채널명').compareDocumentPosition(first) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
      expect(screen.getByRole('link', { name: '로그인' }).getAttribute('href')).toContain('login')
      expect(screen.queryByRole('textbox')).toBeNull()
      expect(screen.getAllByText(/^본문/).map(x => x.textContent)).toEqual(roots.map(x => x.body))
      click('더보기')
      await screen.findByText('본문0')
      click('답글 보기')
      await screen.findByText('본문40')
      expect(screen.getAllByText(/^본문/)).toHaveLength(41)
      click('더보기')
      await screen.findByText('본문41')
      expect(screen.getAllByText(/^본문/).map(x => x.textContent)).toEqual([
        '본문20', ...rows(21,21).map(x => x.body), ...rows(0,20).reverse().map(x => x.body),
      ])
      expect(screen.queryByRole('button', { name: '더보기' })).toBeNull()
      cleanup()
    }
  })

  it('should retry only the failed list and preserve loaded rows playback and replay chat when a page fails', async () => {
    read.mockResolvedValueOnce(page([row(1, { hasReplies: true })]))
      .mockResolvedValueOnce(page([row(2)], 'next')).mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValueOnce(page([row(3)]))
    open(true)
    await screen.findByText('본문1')
    const video = document.querySelector('video')!
    fireEvent.loadedMetadata(video)
    await waitFor(() => expect(fetchReplayChat).toHaveBeenCalled())
    fireEvent.play(video)
    fireEvent.timeUpdate(video, { target: { currentTime: 1 } })
    await screen.findByText('채팅글')
    click('답글 보기')
    await screen.findByText('본문2')
    click('더보기')
    await screen.findByRole('button', { name: '다시 시도' })
    expect(screen.getByText('본문2')).toBeTruthy()
    click('다시 시도')
    await screen.findByText('본문3')
    expect(read.mock.calls.map(([, query]) => [query.parentId, query.cursor])).toEqual([
      [undefined, undefined], [1, undefined], [1, 'next'], [1, 'next'],
    ])
    expect(screen.getByText('본문1')).toBeTruthy()
    expect(screen.getByText('본문2')).toBeTruthy()
    expect(document.querySelector('video')).toBe(video)
    expect(video.currentTime).toBe(1)
    expect(screen.getByText('채팅글')).toBeTruthy()
  })
})

describe('VideoComments', () => {
  it('should show a new root first once with name and time when registration succeeds', async () => {
    read.mockResolvedValueOnce(page([row()])).mockResolvedValue(page([row(99), row()]))
    open()
    await screen.findByText('본문1')
    post('본문99')
    await screen.findByText('본문99', { selector: 'p' })
    expect(screen.getAllByText(/^본문/).map(x => x.textContent)).toEqual(['본문99','본문1'])
    expect(screen.getByText('회원99')).toBeTruthy()
    expect(document.querySelector('time')?.dateTime).toBe('2026-12-01T00:00:00Z')
    expect(send).toHaveBeenCalledWith(12, { body: '본문99' }, expect.any(String))
    expect(screen.getByDisplayValue('')).toBeTruthy()
  })

  it('should open target replies and refresh only the first or already expanded pages when a reply is posted', async () => {
    const root = page([row(1, { hasReplies: true })])
    read.mockImplementation(async (_, { parentId, cursor }) => {
      if (!parentId) return root
      if (cursor) return page([row(99),row(100)])
      return page([...rows(2,19),row(98)],'more')
    })
    send.mockResolvedValueOnce({ id: 98 }).mockResolvedValueOnce({ id: 100 })
    open()
    await screen.findByText('본문1')
    reply('본문98')
    await screen.findByText('본문98')
    expect(send).toHaveBeenCalledWith(12, { body: '본문98', parentId: 1 }, expect.any(String))
    click('더보기')
    await screen.findByText('본문99')
    read.mockClear()
    read.mockImplementation(async (_, { parentId, cursor }) =>
      parentId ? cursor ? page([row(99),row(100),row(101)]) : page(rows(2),'more') : root)
    reply('본문100')
    await screen.findByText('본문101')
    expect(read.mock.calls.map(([,query]) => [query.parentId,query.cursor])).toEqual([[1,undefined],[1,'more']])
  })

  it('should show 답글을 등록했습니다 and 더보기 when a new reply is beyond the expanded range', async () => {
    read.mockImplementation(async (_, { parentId, cursor }) =>
      !parentId ? page([row()]) : cursor ? page([row(99)]) : page(rows(2),'next'))
    open()
    await screen.findByText('본문1')
    reply('본문99')
    await screen.findByText('답글을 등록했습니다')
    expect(screen.queryByText('본문99')).toBeNull()
    click('더보기')
    await screen.findByText('본문99')
  })

  it('should display literal markup and line breaks when rendering multiline text', async () => {
    read.mockResolvedValue(page([row(1, { body: '<b>첫째</b>\n둘째' })]))
    open()
    const body = await screen.findByText(/<b>첫째/)
    expect(body.textContent).toBe('<b>첫째</b>\n둘째')
    expect(body.querySelector('b')).toBeNull()
  })

  it('should mark the row 수정됨 in place when a save succeeds', async () => {
    read.mockResolvedValueOnce(page([row(2, { canEdit: false }),row()]))
      .mockResolvedValue(page([row(2, { canEdit: false }),row(1, { version: 2, body: '본문수정', editedAt: '2026-12-02T00:00:00Z' })]))
    open()
    await screen.findByText('본문1')
    save('본문수정')
    await screen.findByText('수정됨')
    expect(edit).toHaveBeenCalledWith(12,1,{ body: '본문수정', version: 1 })
    expect(screen.getAllByText(/^본문/).map(node => node.textContent)).toEqual(['본문2','본문수정'])
  })

  it('should offer only permitted actions and hide the post immediately on confirmation when deletion succeeds', async () => {
    const refresh = pending<CommentPage>()
    read.mockResolvedValueOnce(page([row(1, { canEdit: false })])).mockReturnValue(refresh.promise)
    open()
    await screen.findByText('본문1')
    expect(screen.queryByRole('button', { name: '수정' })).toBeNull()
    click('삭제')
    expect(remove).not.toHaveBeenCalled()
    click('취소')
    expect(screen.getByText('본문1')).toBeTruthy()
    click('삭제')
    confirm()
    await waitFor(() => expect(screen.queryByText('본문1')).toBeNull())
    expect(remove).toHaveBeenCalledWith(12,1)
    expect(screen.queryByText('회원1')).toBeNull()
    await act(async () => refresh.finish(page([])))
    await screen.findByText('아직 댓글이 없습니다')
  })

  it('should drop the deleted root placeholder when its last visible reply is removed', async () => {
    read.mockResolvedValueOnce(page([deleted])).mockResolvedValueOnce(page([row(2)],null,false))
      .mockResolvedValue(page([]))
    open()
    await screen.findByText(gone)
    click('답글 보기')
    await screen.findByText('본문2')
    expect(screen.queryByRole('button',{ name:'답글' })).toBeNull()
    click('삭제')
    confirm()
    await screen.findByText('아직 댓글이 없습니다')
    expect(screen.queryByText(gone)).toBeNull()
    expect(screen.queryByText('본문2')).toBeNull()
  })

  it('should replace writing and editing with timed or permanent notices and keep allowed deletes when the viewer is restricted', async () => {
    for (const reason of [timed, limited, retry]) {
      read.mockResolvedValue(page([row(1,{ canEdit:false })],null,false,reason))
      open()
      await screen.findByText(reason)
      expect(screen.queryByRole('textbox')).toBeNull()
      expect(screen.queryByRole('button',{ name:'수정' })).toBeNull()
      expect(screen.queryByRole('button',{ name:'답글' })).toBeNull()
      expect(button('삭제')).toBeTruthy()
      cleanup()
    }
  })

  it('should show 아직 댓글이 없습니다 when the root list is empty', async () => {
    read.mockResolvedValue(page([]))
    open()
    await screen.findByText('아직 댓글이 없습니다')
  })

  it('should ignore extra clicks and reuse only an uncertain key when retrying before changing input or target or starting a new post', async () => {
    const first = pending<{ id: number }>()
    send.mockReturnValueOnce(first.promise).mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValueOnce({ id: 9 }).mockResolvedValueOnce({ id: 10 })
    open()
    await screen.findByText('본문1')
    post('처음')
    click('등록')
    await waitFor(() => expect(send).toHaveBeenCalledTimes(1))
    await act(async () => first.finish({ id: 7 }))
    await waitFor(() => expect(screen.getByDisplayValue('')).toBeTruthy())
    post('처음')
    await screen.findByText(retry)
    post('변경')
    await waitFor(() => expect(screen.getByDisplayValue('')).toBeTruthy())
    reply('변경')
    await waitFor(() => expect(send).toHaveBeenCalledTimes(4))
    const keys = send.mock.calls.map(call => call[2])
    expect(new Set(keys).size).toBe(4)
    for (const key of keys) expect(key).toMatch(/^[\da-f]{8}(-[\da-f]{4}){3}-[\da-f]{12}$/i)
  })

  it('should discard the old threads drafts and late responses when changing the video or member', async () => {
    const late = pending<CommentPage>()
    read.mockResolvedValueOnce(page([row()],'next')).mockReturnValueOnce(late.promise)
      .mockResolvedValueOnce(page([row(2)])).mockResolvedValueOnce(page([row(3)]))
    const change = open()
    await screen.findByText('본문1')
    type('댓글 입력','이전 입력')
    click('더보기')
    await waitFor(() => expect(read).toHaveBeenCalledTimes(2))
    change(13,7)
    await screen.findByText('본문2')
    await act(async () => late.finish(page([row(4)])))
    expect(screen.queryByText('본문1')).toBeNull()
    expect(screen.queryByText('본문4')).toBeNull()
    expect(screen.queryByDisplayValue('이전 입력')).toBeNull()
    type('댓글 입력','다른 계정')
    change(13,8)
    await screen.findByText('본문3')
    expect(screen.queryByDisplayValue('다른 계정')).toBeNull()
    expect(screen.queryByText('본문2')).toBeNull()
    expect(read.mock.calls.map(call => call[0])).toEqual([12,12,13,13])
  })

  it('should keep a confirmed deletion hidden when a previous list request finishes late', async () => {
    const late = pending<CommentPage>()
    read.mockResolvedValueOnce(page([row()],'next')).mockReturnValueOnce(late.promise).mockResolvedValue(page([]))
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

  it('should show the specific reason by the retained input when blank text or character and byte limits reject a post or edit', async () => {
    for (const [value,message] of [['  ','본문을 입력해 주세요'],['가'.repeat(501),'500자까지 입력할 수 있습니다'],
      ['a' + '\u0301'.repeat(1999) + 'bc','4,000바이트까지 입력할 수 있습니다']]) {
      send.mockRejectedValueOnce(new ApiError(400, { code: 'INVALID_INPUT', message }))
      edit.mockRejectedValueOnce(new ApiError(400, { code: 'INVALID_INPUT', message }))
      open()
      await screen.findByText('본문1')
      post(value)
      await screen.findByText(message)
      expect((screen.getByRole('textbox',{ name:'댓글 입력' }) as HTMLTextAreaElement).value).toBe(value)
      save(value)
      await waitFor(() => expect(screen.getAllByText(message)).toHaveLength(2))
      expect((screen.getByRole('textbox',{ name:'수정 입력' }) as HTMLTextAreaElement).value).toBe(value)
      cleanup()
    }
  })

  it('should show 잠시 후 다시 시도해 주세요 with the draft when a post or edit exceeds the limit', async () => {
    const denied = new ApiError(429, { code: 'VIDEO_COMMENT_RATE_LIMITED', message: retry })
    send.mockRejectedValueOnce(denied)
    edit.mockRejectedValueOnce(denied)
    open()
    await screen.findByText('본문1')
    post('새 댓글')
    await screen.findByText(retry)
    save('수정 댓글')
    await waitFor(() => expect(screen.getAllByText(retry)).toHaveLength(2))
    expect(screen.getByDisplayValue('새 댓글')).toBeTruthy()
    expect(screen.getByDisplayValue('수정 댓글')).toBeTruthy()
  })

  it('should reuse the second reply key when the first success is held across displacement and reopening of the twentieth root then released after the second reply loses its response', async () => {
    const first = pending<{ id: number }>()
    send.mockReturnValueOnce(first.promise).mockResolvedValueOnce({ id: 99 })
      .mockRejectedValueOnce(new Error('offline')).mockResolvedValue({ id: 102 })
    read.mockResolvedValueOnce(page(rows(1))).mockResolvedValueOnce(page([row(99), ...rows(1, 19)], 'next'))
      .mockResolvedValueOnce(page([row(20)])).mockResolvedValue(page([row(101), row(102)]))
    open()
    await screen.findByText('본문20')
    fireEvent.click(screen.getAllByRole('button', { name: '답글' })[19])
    type('답글 입력', '첫 답글')
    click('답글 등록')
    post('본문99')
    await screen.findByText('본문99', { selector: 'p' })
    expect(screen.queryByText('본문20')).toBeNull()
    click('더보기')
    await screen.findByText('본문20')
    fireEvent.click(screen.getAllByRole('button', { name: '답글' })[20])
    type('답글 입력', '둘째 답글')
    click('답글 등록')
    await screen.findByText(retry)
    const key = send.mock.calls[2][2]
    expect(key).not.toBe(send.mock.calls[0][2])
    await act(async () => first.finish({ id: 101 }))
    click('답글 등록')
    await waitFor(() => expect(send).toHaveBeenCalledTimes(4))
    expect(send).toHaveBeenLastCalledWith(12, { body: '둘째 답글', parentId: 20 }, key)
  })

  it('should offer a reply list retry without posting twice when the first reply succeeds but its initial refresh fails', async () => {
    read.mockResolvedValueOnce(page([row()])).mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValue(page([row(99)]))
    open()
    await screen.findByText('본문1')
    reply('본문99')
    fireEvent.click(await screen.findByRole('button', { name: '다시 시도' }))
    await screen.findByText('본문99', { selector: 'p' })
    expect(send).toHaveBeenCalledTimes(1)
  })

  it('should keep a newly displayed first reply when a root refresh triggered by editing another root is held with no replies and released after the reply refresh', async () => {
    const roots = pending<CommentPage>()
    read.mockResolvedValueOnce(page([row(1, { canEdit: false }), row(2)]))
      .mockReturnValueOnce(roots.promise).mockResolvedValue(page([row(99)]))
    open()
    await screen.findByText('본문1')
    save('바뀐 글')
    await waitFor(() => expect(read).toHaveBeenCalledTimes(2))
    fireEvent.click(screen.getAllByRole('button', { name: '답글' })[0])
    type('답글 입력', '본문99')
    click('답글 등록')
    await screen.findByText('본문99', { selector: 'p' })
    await act(async () => roots.finish(page([row(1), row(2, { body: '바뀐 글' })])))
    await screen.findByText('바뀐 글', { selector: 'p' })
    expect(screen.getByText('본문99')).toBeTruthy()
    expect(button('답글 접기')).toBeTruthy()
  })

  it('should hide the expanded last reply and author when another window deletes it and edits the root before a conflict lookup returns the newer root with no replies', async () => {
    edit.mockRejectedValueOnce(new ApiError(409, { code: 'VIDEO_COMMENT_CONFLICT' }))
    current.mockResolvedValueOnce(row(1, { version: 2, body: '새 원댓글' }))
    read.mockResolvedValueOnce(page([row(1, { hasReplies: true })])).mockResolvedValue(page([row(2, { canEdit: false })]))
    open()
    await screen.findByText('본문1')
    click('답글 보기')
    await screen.findByText('본문2')
    save('내 입력')
    await screen.findByText('새 원댓글')
    expect(screen.queryByText('본문2')).toBeNull()
    expect(screen.queryByText('회원2')).toBeNull()
    expect(screen.getByDisplayValue('내 입력')).toBeTruthy()
  })

  it('should retain the active restriction and hide reply editing when an unrestricted reply fetch is held until a rejected root submission refreshes the restriction', async () => {
    const replies = pending<CommentPage>()
    const parent = row(1, { hasReplies: true, canEdit: false })
    read.mockResolvedValueOnce(page([parent])).mockReturnValueOnce(replies.promise)
      .mockResolvedValue(page([parent], null, false, timed))
    send.mockRejectedValueOnce(new ApiError(403, { code: 'CHANNEL_RESTRICTED', message: limited }))
    open()
    await screen.findByText('본문1')
    click('답글 보기')
    post('등록 시도')
    await screen.findByText(timed)
    click('닫기')
    await act(async () => replies.finish(page([row(2)])))
    await screen.findByText('본문2')
    expect(screen.getByText(timed)).toBeTruthy()
    expect(screen.queryByRole('button', { name: '수정' })).toBeNull()
  })

  it('should restore root and reply writing when an initially restricted member opens a writable reply list after the restriction expires', async () => {
    const parent = row(1, { hasReplies: true, canEdit: false })
    read.mockResolvedValueOnce(page([parent], null, false, timed)).mockResolvedValueOnce(page([row(2)]))
      .mockResolvedValue(page([parent]))
    open()
    await screen.findByText(timed)
    click('답글 보기')
    await screen.findByText('본문2')
    await screen.findByLabelText('댓글 입력')
    expect(screen.queryByText(timed)).toBeNull()
    click('답글')
    expect(screen.getByLabelText('답글 입력')).toBeTruthy()
  })

  it('should hide the last reply and author when the viewer expands it then another root edit refreshes the parent with no replies', async () => {
    read.mockResolvedValueOnce(page([row(1, { hasReplies: true, canEdit: false }), row(2)]))
      .mockResolvedValueOnce(page([row(3, { canEdit: false })]))
      .mockResolvedValue(page([row(1), row(2, { body: '바뀐 글' })]))
    open()
    await screen.findByText('본문1')
    click('답글 보기')
    await screen.findByText('본문3')
    save('바뀐 글')
    await screen.findByText('바뀐 글', { selector: 'p' })
    expect(screen.queryByText('본문3')).toBeNull()
    expect(screen.queryByText('회원3')).toBeNull()
    expect(screen.queryByRole('button', { name: '답글 접기' })).toBeNull()
  })

  it('should retain version three for display and draft resubmission when a deferred conflict lookup returns version two after a new root refresh shows version three', async () => {
    const lookup = pending<VisibleComment>()
    current.mockReturnValueOnce(lookup.promise)
    edit.mockRejectedValueOnce(new ApiError(409, { code: 'VIDEO_COMMENT_CONFLICT', message: '다른 창에서 수정했습니다' }))
    read.mockResolvedValueOnce(page([row()])).mockResolvedValue(page([row(99), row(1, { body: '세 번째', version: 3 })]))
    open()
    await screen.findByText('본문1')
    save('내 입력')
    await waitFor(() => expect(current).toHaveBeenCalledWith(12, 1))
    post('본문99')
    await screen.findByText('세 번째')
    await act(async () => lookup.finish(row(1, { body: '두 번째', version: 2 })))
    await screen.findByText('다른 창에서 수정했습니다')
    expect(screen.getByText('세 번째')).toBeTruthy()
    expect(screen.getByDisplayValue('내 입력')).toBeTruthy()
    click('저장')
    await waitFor(() => expect(edit).toHaveBeenLastCalledWith(12, 1, { body: '내 입력', version: 3 }))
  })

  it('should hide editing but keep deletion on expanded replies when a rejected root submission refreshes the list with an active restriction', async () => {
    const parent = row(1, { hasReplies: true, canEdit: false, canDelete: false })
    read.mockResolvedValueOnce(page([parent])).mockResolvedValueOnce(page([row(2)]))
      .mockResolvedValue(page([parent], null, false, timed))
    send.mockRejectedValueOnce(new ApiError(403, { code: 'CHANNEL_RESTRICTED', message: limited }))
    open()
    await screen.findByText('본문1')
    click('답글 보기')
    await screen.findByText('본문2')
    expect(button('수정')).toBeTruthy()
    post('등록 시도')
    await screen.findByText(timed)
    expect(screen.queryByRole('button', { name: '수정' })).toBeNull()
    expect(button('삭제')).toBeTruthy()
    expect(screen.getByText('본문2')).toBeTruthy()
  })

  it('should keep both unsent drafts independently dismissible when two pending replies receive parent deletion errors in sequence after both submits', async () => {
    read.mockResolvedValueOnce(page([row(), row(2)])).mockResolvedValue(page([]))
    const first = pending<void>()
    const second = pending<void>()
    for (const response of [first, second]) {
      send.mockImplementationOnce(async () => {
        await response.promise
        throw new ApiError(409, { code: 'VIDEO_COMMENT_PARENT_DELETED', message: '삭제된 댓글입니다' })
      })
    }
    open()
    await screen.findByText('본문1')
    for (const draft of ['첫 초안', '둘째 초안']) {
      fireEvent.click(screen.getAllByRole('button', { name: '답글' })[0])
      fireEvent.change(screen.getAllByLabelText('답글 입력').at(-1)!, { target: { value: draft } })
      fireEvent.click(screen.getAllByRole('button', { name: '답글 등록' }).at(-1)!)
    }
    await act(async () => first.finish())
    await screen.findByText('아직 댓글이 없습니다')
    expect(screen.getByDisplayValue('첫 초안')).toBeTruthy()
    await act(async () => second.finish())
    await screen.findByDisplayValue('둘째 초안')
    expect(screen.getByDisplayValue('첫 초안')).toBeTruthy()
    fireEvent.click(screen.getAllByRole('button', { name: '닫기' })[0])
    expect(screen.queryByDisplayValue('첫 초안')).toBeNull()
    expect(screen.getByDisplayValue('둘째 초안')).toBeTruthy()
    click('닫기')
    expect(screen.queryByDisplayValue('둘째 초안')).toBeNull()
  })

  it('should retain the reply draft and uncertain key when a lost reply response on the twentieth root is followed by a new root refresh and loading the displaced root again', async () => {
    read.mockResolvedValueOnce(page(rows(1))).mockResolvedValueOnce(page([row(99), ...rows(1, 19)], 'next'))
      .mockResolvedValueOnce(page([row(20)])).mockResolvedValue(page([row(101)]))
    send.mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce({ id: 99 }).mockResolvedValue({ id: 101 })
    open()
    await screen.findByText('본문20')
    fireEvent.click(screen.getAllByRole('button', { name: '답글' })[19])
    type('답글 입력', '결과 불명')
    click('답글 등록')
    await screen.findByText(retry)
    const key = send.mock.calls[0][2]
    expect(key).toBeTruthy()
    post('본문99')
    await screen.findByText('본문99', { selector: 'p' })
    expect(screen.queryByText('본문20')).toBeNull()
    click('더보기')
    await screen.findByText('본문20')
    fireEvent.click(screen.getAllByRole('button', { name: '답글' })[20])
    expect(screen.getByDisplayValue('결과 불명')).toBeTruthy()
    click('답글 등록')
    await waitFor(() => expect(send).toHaveBeenLastCalledWith(12, { body: '결과 불명', parentId: 20 }, key))
  })

  it('should fetch one latest post and retain the draft for resubmission when an edit conflicts', async () => {
    edit.mockRejectedValueOnce(new ApiError(409, { code: 'VIDEO_COMMENT_CONFLICT' }))
    current.mockResolvedValueOnce(row(1, { body:'다른 창', version:2 }))
    open()
    await screen.findByText('본문1')
    save('내 입력')
    await screen.findByText('다른 창')
    expect(current).toHaveBeenCalledWith(12,1)
    expect(screen.getByDisplayValue('내 입력')).toBeTruthy()
    click('저장')
    await waitFor(() => expect(edit).toHaveBeenLastCalledWith(12,1,{ body:'내 입력', version:2 }))
  })

  it('should immediately hide the parent text and author but keep the draft and unrelated posts when a reply reports parent deletion and the root refresh fails', async () => {
    const message = '삭제된 댓글에는 답글을 쓸 수 없습니다'
    const refresh = pending<CommentPage>()
    read.mockResolvedValueOnce(page([row(), row(2)])).mockImplementationOnce(async () => {
      await refresh.promise
      throw new Error('offline')
    })
    send.mockRejectedValueOnce(new ApiError(409, { code: 'VIDEO_COMMENT_PARENT_DELETED', message }))
    open()
    await screen.findByText('본문1')
    expect(screen.getByText('회원1')).toBeTruthy()
    fireEvent.click(screen.getAllByRole('button', { name: '답글' })[0])
    type('답글 입력', '남은 입력')
    click('답글 등록')
    await screen.findByText(message)
    await waitFor(() => expect(screen.queryByText('본문1')).toBeNull())
    expect(screen.queryByText('회원1')).toBeNull()
    refresh.finish(page([]))
    await screen.findByRole('button', { name: '다시 시도' })
    expect(screen.queryByText('본문1')).toBeNull()
    expect(screen.queryByText('회원1')).toBeNull()
    expect(screen.getByDisplayValue('남은 입력')).toBeTruthy()
    expect(screen.getByText('본문2')).toBeTruthy()
  })

  it('should keep a deleted root masked with its existing replies when a stale single post lookup from an edit conflict finishes after a reply reports parent deletion', async () => {
    const lookup = pending<VisibleComment>()
    current.mockReturnValueOnce(lookup.promise)
    edit.mockRejectedValueOnce(new ApiError(409, { code: 'VIDEO_COMMENT_CONFLICT', message: '수정 충돌' }))
    send.mockRejectedValueOnce(new ApiError(409, { code: 'VIDEO_COMMENT_PARENT_DELETED', message: '삭제된 댓글에는 답글을 쓸 수 없습니다' }))
    read.mockResolvedValueOnce(page([row(1, { hasReplies: true })]))
      .mockResolvedValueOnce(page([deleted]))
      .mockResolvedValue(page([row(2)], null, false))
    open()
    await screen.findByText('본문1')
    save('수정 초안')
    await waitFor(() => expect(current).toHaveBeenCalledWith(12, 1))
    reply('답글 초안')
    await screen.findByText(gone)
    await act(async () => lookup.finish(row(1, { body: '삭제 전 조회', version: 2, hasReplies: true })))
    click('답글 보기')
    await screen.findByText('본문2')
    expect(screen.queryByText('삭제 전 조회')).toBeNull()
    expect(screen.queryByText('회원1')).toBeNull()
    expect(screen.getByText(gone)).toBeTruthy()
    expect(screen.getByDisplayValue('답글 초안')).toBeTruthy()
  })

  it('should retain a dismissible draft and refusal above the list without resending when the parent disappears during submission', async () => {
    const message = '삭제된 댓글에는 답글을 쓸 수 없습니다'
    send.mockRejectedValueOnce(new ApiError(409,{ code:'VIDEO_COMMENT_PARENT_DELETED',message }))
    read.mockResolvedValueOnce(page([row()])).mockResolvedValue(page([]))
    open()
    await screen.findByText('본문1')
    reply('남은 입력')
    const empty = await screen.findByText('아직 댓글이 없습니다')
    const notice = screen.getByText(message)
    expect(notice.compareDocumentPosition(empty) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(screen.queryByText('본문1')).toBeNull()
    expect(screen.getByDisplayValue('남은 입력')).toBeTruthy()
    click('닫기')
    expect(screen.queryByDisplayValue('남은 입력')).toBeNull()
    expect(send).toHaveBeenCalledTimes(1)
  })

  it('should show the returned denial and refresh current permissions when a post retry or edit reports a restriction', async () => {
    const denied = new ApiError(403,{ code:'CHANNEL_RESTRICTED', message:timed })
    for (const action of [post,save]) {
      read.mockResolvedValueOnce(page([row()])).mockResolvedValue(page([row(1,{ canEdit:false })],null,false,limited))
      send.mockRejectedValue(denied)
      edit.mockRejectedValue(denied)
      open()
      await screen.findByText('본문1')
      action('임시')
      await screen.findByText(limited)
      expect(screen.getByText(timed)).toBeTruthy()
      expect(screen.queryByRole('button',{ name:'수정' })).toBeNull()
      expect(screen.queryByRole('button',{ name:'등록' })).toBeNull()
      cleanup()
    }
  })

  it('should clear the whole thread and drafts when a request reports VIDEO_NOT_FOUND', async () => {
    read.mockResolvedValueOnce(page([row(1,{ hasReplies:true })])).mockResolvedValueOnce(page([row(2)]))
    send.mockRejectedValue(new ApiError(404,{ code:'VIDEO_NOT_FOUND',message:'볼 수 없는 동영상입니다' }))
    open()
    await screen.findByText('본문1')
    click('답글 보기')
    await screen.findByText('본문2')
    post('입력')
    await screen.findByText('볼 수 없는 동영상입니다')
    expect(screen.queryAllByText(/^본문|^회원/)).toHaveLength(0)
    expect(screen.queryByRole('textbox')).toBeNull()
    expect(screen.queryByDisplayValue('입력')).toBeNull()
  })

  it('should retain the draft and retry with the same registration key when a temporary failure leaves the result uncertain', async () => {
    for (const failure of [new Error('offline'),new ApiError(503,{ code:'SERVICE_UNAVAILABLE', message:retry })]) {
      send.mockClear().mockRejectedValueOnce(failure).mockResolvedValueOnce({ id:99 })
      read.mockResolvedValueOnce(page([row()])).mockResolvedValueOnce(page([row(99),row()]))
      open()
      await screen.findByText('본문1')
      post('본문99')
      await screen.findByText(retry)
      expect(screen.getByDisplayValue('본문99')).toBeTruthy()
      click('등록')
      await screen.findByText('본문99')
      expect(send.mock.calls[1]).toEqual(send.mock.calls[0])
      cleanup()
    }
  })

  it('should remove stale text and author when another window confirms deletion on refresh or after a conflict', async () => {
    for (const status of [404,409]) {
      edit.mockRejectedValueOnce(new ApiError(status,{ code: status === 409 ? 'VIDEO_COMMENT_CONFLICT' : 'VIDEO_COMMENT_NOT_FOUND' }))
      current.mockRejectedValue(new ApiError(404,{ code:'VIDEO_COMMENT_NOT_FOUND' }))
      read.mockResolvedValueOnce(page([row()])).mockResolvedValue(page([deleted]))
      open()
      await screen.findByText('본문1')
      save('내 수정')
      await screen.findByText(gone)
      expect(screen.queryByText('본문1')).toBeNull()
      expect(screen.queryByText('회원1')).toBeNull()
      expect(screen.queryByDisplayValue('내 수정')).toBeNull()
      cleanup()
    }
  })
})
