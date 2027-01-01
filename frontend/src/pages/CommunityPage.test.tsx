import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { Link, MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import * as posts from '../api/community.ts'
import { ApiError } from '../api/client.ts'
import { fetchMyChannel } from '../api/channels.ts'
import { fetchFollowing } from '../api/follows.ts'
import ChannelPage from './ChannelPage.tsx'
import MyChannelPage from './MyChannelPage.tsx'
import CommunityPage, { PostList } from './CommunityPage.tsx'
import CommunityPostPage from './CommunityPostPage.tsx'
import FollowingPage from './FollowingPage.tsx'
import FollowButton from './FollowButton.tsx'
import { FollowingPostsSection } from './FollowingPostsSection.tsx'

vi.mock('../api/community.ts', () => ({
  fetchPosts: vi.fn(), fetchPost: vi.fn(), fetchFollowingPosts: vi.fn(), createPost: vi.fn(),
  editPost: vi.fn(), deletePost: vi.fn(), likePost: vi.fn(), unlikePost: vi.fn(), fetchPostComments: vi.fn(),
}))
vi.mock('../api/channels.ts', () => ({ fetchMyChannel: vi.fn(), fetchChannel: async () => channel }))
vi.mock('../api/members.ts', () => ({ fetchMe: async () => member }))
vi.mock('../api/follows.ts', () => ({
  fetchFollowing: vi.fn(), fetchFollowStatus: async () => ({ following: false, notifying: false }),
  follow: async () => undefined, unfollow: async () => undefined,
}))
vi.mock('../api/studioTerms.ts', () => ({ fetchStudioTerms: async () => ({ agreed: false }), agreeStudioTerms: async () => undefined }))
vi.mock('../api/videos.ts', () => ({ fetchFollowingVideos: async () => ({ items: [], hasMore: false }) }))
vi.mock('../components/ChatPanel.tsx', () => ({ default: () => null }))
vi.mock('./LivePlayer.tsx', () => ({ PlayerArea: () => null }))
vi.mock('../components/useCategoryFollows.ts', () => ({ useCategoryFollows: () => ({ items: [], list: { data: [] }, changes: {} }) }))

const channel = {
  id: 7, name: '하늘', description: '', live: false, title: '노래', demo: false, followerCount: 0, viewerCount: 0,
  category: null, tags: [], links: [], images: { profile: null, preview: null, banner: null },
}
const member = { id: 1, nickname: '주인', role: 'STREAMER', profileImage: null }
const post: posts.PostItem = {
  id: 3, channelId: 7, channelName: '하늘', body: '오늘 소식', createdAt: '2025-01-02T03:04:00Z',
  editedAt: null, version: 1, liked: false, likeCount: 2, commentCount: 0, canEdit: true, canDelete: true,
}
const card = { ...post, preview: post.body }
const liked = { ...post, liked: true, likeCount: 3 }
const list = vi.mocked(posts.fetchPosts)
const detail = vi.mocked(posts.fetchPost)
const news = vi.mocked(posts.fetchFollowingPosts)
const create = vi.mocked(posts.createPost)
const page = (item = post) => ({ items: [item], nextCursor: null })
const managed = <PostList channelId={7} memberId={1} manage />
const btn = (name: string | RegExp) => screen.getByRole('button', { name })
const click = async (name: string | RegExp) => fireEvent.click(await screen.findByRole('button', { name }))
const type = (body: string) => fireEvent.change(screen.getByRole('textbox'), { target: { value: body } })
const input = () => (screen.getByRole('textbox') as HTMLTextAreaElement).value
const failure = new ApiError(503, { message: '잠시 후 다시 시도해 주세요' })
const missing = new ApiError(404, { code: 'COMMUNITY_POST_NOT_FOUND' })
let client: QueryClient

function open(path = '/manage', user: typeof member | null = member) {
  client = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } })
  client.setQueryData(['me'], user)
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[path]}>
        <Link to="/away">나가기</Link>
        <Routes>
          <Route path="/channels/:channelId" element={<ChannelPage />} />
          <Route path="/channels/:channelId/community" element={<CommunityPage />} />
          <Route path="/posts/:id" element={<CommunityPostPage />} />
          <Route path="/me" element={<MyChannelPage />} />
          <Route path="/following" element={<FollowingPage />} />
          <Route path="/follow" element={<><FollowButton channelId={7} channelName="하늘" /><FollowingPostsSection memberId={1} /></>} />
          <Route path="/manage" element={managed} />
          <Route path="/login" element={<p>로그인 화면</p>} />
          <Route path="/away" element={<Link to="/manage">관리로</Link>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(fetchMyChannel).mockResolvedValue(channel)
  vi.mocked(fetchFollowing).mockResolvedValue({ items: [], hasMore: false })
  list.mockResolvedValue(page())
  detail.mockResolvedValue(post)
  news.mockResolvedValue({ items: [card] })
  create.mockResolvedValue({ id: 4 })
  vi.mocked(posts.fetchPostComments).mockResolvedValue({ items: [], nextCursor: null, canWrite: false, restrictionMessage: null })
})
afterEach(cleanup)

function deferred<T>() {
  let finish!: (value: T) => void
  const promise = new Promise<T>((resolve) => { finish = resolve })
  return { promise, finish }
}

async function editor() {
  open()
  await screen.findByText(post.body)
  type('내 입력')
}

async function submitDraft() {
  await click('등록')
  await screen.findByText('잠시 후 다시 시도해 주세요')
}

describe('CommunityPage', () => {
  it('should open the post from the offline channel link without management controls when a guest or owner browses publicly', async () => {
    for (const user of [null, member]) {
      open('/channels/7', user)
      fireEvent.click(await screen.findByRole('link', { name: '커뮤니티' }))
      const link = await screen.findByRole('link', { name: /오늘 소식/ })
      expect(link.getAttribute('href')).toBe('/posts/3')
      expect(screen.queryByRole('textbox')).toBeNull()
      expect(screen.queryByRole('button', { name: /수정|삭제/ })).toBeNull()
      fireEvent.click(link)
      await waitFor(() => expect(detail).toHaveBeenCalled())
      expect(await screen.findByText(post.body)).toBeTruthy()
      expect(screen.queryByRole('button', { name: /수정|삭제|등록/ })).toBeNull()
      cleanup()
      detail.mockClear()
    }
  })
})

describe('MyChannelPage', () => {
  it('should show management only on the consenting streamer owner tab when switching roles and tabs', async () => {
    for (const role of ['STREAMER', 'MEMBER', 'OPERATOR']) {
      open('/me?tab=커뮤니티', { ...member, role })
      await screen.findByRole('tab', { name: '커뮤니티', selected: true })
      if (role === 'STREAMER') {
        await screen.findByText(post.body)
        expect(btn('수정')).toBeTruthy()
        expect(btn('삭제')).toBeTruthy()
        expect(btn('등록')).toBeTruthy()
        fireEvent.click(screen.getByRole('tab', { name: '홈' }))
      } else {
        expect(await screen.findByText('등록된 콘텐츠가 없습니다.')).toBeTruthy()
      }
      expect(screen.queryByRole('button', { name: /수정|등록|삭제/ })).toBeNull()
      cleanup()
    }
  })

  it('should reload the channel on the same tab after consent and keep public reading after cancellation when terms are pending', async () => {
    vi.mocked(fetchMyChannel).mockRejectedValueOnce(new ApiError(403, { code: 'STUDIO_TERMS_NOT_AGREED' }))
    open('/me?tab=커뮤니티')
    await click('약관 동의하기')
    await click('취소')
    expect(btn('약관 동의하기')).toBeTruthy()
    expect(screen.queryByRole('textbox')).toBeNull()
    await click('약관 동의하기')
    fireEvent.click(await screen.findByRole('checkbox', { name: '모두 동의하기' }))
    await click('스튜디오 가입')
    await screen.findByText(post.body)
    expect(fetchMyChannel).toHaveBeenCalledTimes(2)
    expect(screen.getByRole('tab', { name: '커뮤니티', selected: true })).toBeTruthy()
    expect(btn('등록')).toBeTruthy()
    cleanup()
    open('/channels/7/community')
    expect(await screen.findByText(post.body)).toBeTruthy()
  })
})

describe('PostList', () => {
  it('should keep only surviving posts and offer retry when deletion returns 204 and the subsequent list read fails with 503', async () => {
    const survivor = { ...post, id: 4, body: '남는 글' }
    list.mockResolvedValueOnce({ items: [post, survivor], nextCursor: null })
      .mockRejectedValueOnce(failure).mockResolvedValue(page(survivor))
    vi.mocked(posts.deletePost).mockResolvedValueOnce(undefined)
    open()
    await screen.findByText(post.body)
    fireEvent.click(screen.getAllByRole('button', { name: '삭제' })[0])
    await click('삭제 확인')
    await screen.findByRole('button', { name: '다시 시도' })
    expect(posts.deletePost).toHaveBeenCalledWith(post.id)
    expect(screen.queryByText(post.body)).toBeNull()
    expect(screen.getByText(survivor.body)).toBeTruthy()
    expect(screen.getAllByRole('button', { name: '삭제' })).toHaveLength(1)
    await click('다시 시도')
    await waitFor(() => expect(screen.queryByRole('alert')).toBeNull())
    expect(screen.getByText(survivor.body)).toBeTruthy()
  })

  it('should append the remaining post and hide more when the last cursor is null', async () => {
    list.mockResolvedValueOnce({ ...page(), nextCursor: 'next' }).mockResolvedValueOnce(page({ ...post, id: 4, body: '이전 글' }))
    open('/channels/7/community')
    await click('더 보기')
    await screen.findByText('이전 글')
    expect(list.mock.calls[1].slice(0, 2)).toEqual([7, 'next'])
    expect(screen.getByText(post.body)).toBeTruthy()
    expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull()
  })

  it('should display line breaks and literal markup when reading formatted text', async () => {
    list.mockResolvedValue(page({ ...post, body: '<b>첫 줄</b>\n두 번째' }))
    open()
    const body = await screen.findByText('<b>첫 줄</b> 두 번째')
    expect(body.textContent).toBe('<b>첫 줄</b>\n두 번째')
    expect(body.querySelector('b')).toBeNull()
  })

  it('should warn of permanent post and reaction removal and delete only after confirmation when the owner chooses delete', async () => {
    list.mockResolvedValueOnce(page()).mockResolvedValue({ items: [], nextCursor: null })
    open()
    await click('삭제')
    expect(screen.getByText(/좋아요.*댓글.*영구 삭제/)).toBeTruthy()
    await click('취소')
    expect(posts.deletePost).not.toHaveBeenCalled()
    await click('삭제')
    await click('삭제 확인')
    await screen.findByText('아직 게시글이 없습니다')
    expect(posts.deletePost).toHaveBeenCalledWith(3)
    expect(screen.queryByText(post.body)).toBeNull()
  })

  it('should keep the successful result when an older list or detail request resolves late', async () => {
    const old = deferred<posts.PostPage>()
    list.mockResolvedValueOnce(page()).mockReturnValueOnce(old.promise).mockResolvedValue(page(liked))
    open()
    await screen.findByText(post.body)
    act(() => { void client.refetchQueries({ type: 'active' }) })
    await waitFor(() => expect(list).toHaveBeenCalledTimes(2))
    await click('좋아요 2')
    await screen.findByRole('button', { name: '좋아요 3' })
    await act(async () => old.finish(page()))
    expect(btn('좋아요 3').getAttribute('aria-pressed')).toBe('true')
    expect(list.mock.calls[1][2]?.aborted).toBe(true)
  })

  it('should hide the previous draft and personal like state when the account changes', async () => {
    list.mockResolvedValueOnce(page(liked)).mockResolvedValue(page({ ...post, body: '다른 계정' }))
    open('/me?tab=커뮤니티')
    await screen.findByText(post.body)
    type('비밀 초안')
    expect(btn('좋아요 3').getAttribute('aria-pressed')).toBe('true')
    act(() => client.setQueryData(['me'], { ...member, id: 2 }))
    await screen.findByText('다른 계정')
    expect(input()).toBe('')
    expect(btn('좋아요 2').getAttribute('aria-pressed')).toBe('false')
  })

  it('should preserve drafts and loaded rows for retry and block duplicate clicks when saving is pending then fails', async () => {
    let fail!: (reason: Error) => void
    create.mockImplementationOnce(() => new Promise((_, reject) => { fail = reject }))
    await editor()
    await click('등록')
    await waitFor(() => expect((btn('등록') as HTMLButtonElement).disabled).toBe(true))
    fireEvent.click(btn('등록'))
    expect(create).toHaveBeenCalledTimes(1)
    fail(failure)
    await screen.findByText('잠시 후 다시 시도해 주세요')
    expect(input()).toBe('내 입력')
    expect(screen.getByText(post.body)).toBeTruthy()
    await click('등록')
    await waitFor(() => expect(input()).toBe(''))
  })

  it('should distinguish empty content from a failed read and retry in place when loading the first page fails', async () => {
    list.mockRejectedValueOnce(failure).mockResolvedValue({ items: [], nextCursor: null })
    open()
    await screen.findByRole('alert')
    expect(screen.queryByText('아직 게시글이 없습니다')).toBeNull()
    await click('다시 시도')
    expect(await screen.findByText('아직 게시글이 없습니다')).toBeTruthy()
  })
})

describe('PostLikeButton', () => {
  it('should go to login when a guest presses like', async () => {
    open('/posts/3', null)
    await click('좋아요 2')
    expect(await screen.findByText('로그인 화면')).toBeTruthy()
    expect(posts.likePost).not.toHaveBeenCalled()
  })

  it('should refresh the count and personal state when a member likes then unlikes', async () => {
    detail.mockResolvedValueOnce(post).mockResolvedValueOnce(liked).mockResolvedValueOnce(post)
    open('/posts/3')
    await click('좋아요 2')
    expect((await screen.findByRole('button', { name: '좋아요 3' })).getAttribute('aria-pressed')).toBe('true')
    await click('좋아요 3')
    expect((await screen.findByRole('button', { name: '좋아요 2' })).getAttribute('aria-pressed')).toBe('false')
    expect(posts.likePost).toHaveBeenCalledWith(3)
    expect(posts.unlikePost).toHaveBeenCalledWith(3)
  })

  it('should show the duration or permanent notice without adding a like when restricted', async () => {
    for (const message of ['3월 4일 14:06까지 제한', '영구 제한']) {
      vi.mocked(posts.likePost).mockRejectedValue(new ApiError(403, { message }))
      open('/posts/3')
      await click('좋아요 2')
      expect(await screen.findByText(message)).toBeTruthy()
      expect(btn('좋아요 2').getAttribute('aria-pressed')).toBe('false')
      cleanup()
    }
  })

  it('should keep the old count and permit retry when a reaction fails', async () => {
    vi.mocked(posts.likePost).mockRejectedValueOnce(failure)
    detail.mockResolvedValueOnce(post).mockResolvedValue(liked)
    open('/posts/3')
    await click('좋아요 2')
    await screen.findByRole('alert')
    expect(btn('좋아요 2').getAttribute('aria-pressed')).toBe('false')
    await click('좋아요 2')
    expect(await screen.findByRole('button', { name: '좋아요 3' })).toBeTruthy()
  })

  it('should clear the post body and show the deleted notice when a like reports the post is gone and the detail reload fails with 503', async () => {
    vi.mocked(posts.likePost).mockRejectedValueOnce(missing)
    detail.mockResolvedValueOnce(post).mockRejectedValue(failure)
    open('/posts/3')
    await click('좋아요 2')
    await waitFor(() => expect(detail).toHaveBeenCalledTimes(2))
    await waitFor(() => expect(client.isFetching()).toBe(0))
    expect(await screen.findByText('삭제된 게시글입니다')).toBeTruthy()
    expect(screen.queryByText(post.body)).toBeNull()
  })
})

describe('FollowButton', () => {
  it('should exclude the unfollowed channel when the first news response is held until unfollow succeeds and then released', async () => {
    const first = deferred<posts.FollowingPosts>()
    news.mockReturnValueOnce(first.promise).mockResolvedValue({ items: [] })
    open('/follow')
    await screen.findByRole('button', { name: '팔로우' })
    expect(news).toHaveBeenCalledTimes(1)
    act(() => client.setQueryData(['follow', 7], { following: true, notifying: true }))
    await click('팔로잉')
    await click('팔로우 취소')
    await screen.findByRole('button', { name: '팔로우' })
    await act(async () => first.finish({ items: [card] }))
    await screen.findByText('아직 소식이 없습니다')
    expect(news).toHaveBeenCalledTimes(2)
    expect(screen.queryByText(post.body)).toBeNull()
  })

  it('should refresh news for the current account when a channel is followed or unfollowed', async () => {
    news.mockResolvedValueOnce({ items: [] }).mockResolvedValueOnce({ items: [card] }).mockResolvedValue({ items: [] })
    open('/follow')
    await screen.findByText('아직 소식이 없습니다')
    await click('팔로우')
    await screen.findByText(post.body)
    await click('팔로잉')
    await click('팔로우 취소')
    expect(await screen.findByText('아직 소식이 없습니다')).toBeTruthy()
    expect(screen.queryByText(post.body)).toBeNull()
  })
})

describe('FollowingPostsSection', () => {
  it('should show matching channel name date preview likes and zero comments without samples or image slots when opening a card and its detail', async () => {
    open('/following')
    const link = await screen.findByRole('link', { name: /오늘 소식/ })
    expect(link.getAttribute('href')).toBe('/posts/3')
    expect(within(link).getByText('하늘')).toBeTruthy()
    expect(link.querySelector('time')?.dateTime).toBe(post.createdAt)
    expect(within(link).getByLabelText('좋아요 2')).toBeTruthy()
    expect(within(link).getByLabelText('댓글 0')).toBeTruthy()
    expect(link.querySelector('img,[class*="postImage"]')).toBeNull()
    expect(within(screen.getByRole('region', { name: '최근 소식' })).getAllByRole('link')).toHaveLength(1)
    fireEvent.click(link)
    await screen.findByRole('button', { name: '좋아요 2' })
    expect(screen.getByText('하늘')).toBeTruthy()
    expect(screen.getByText(post.body)).toBeTruthy()
    expect(screen.getByText('댓글 0')).toBeTruthy()
    expect(document.querySelector('time')?.dateTime).toBe(post.createdAt)
  })
})

describe('FollowingPage', () => {
  it('should refresh text and counts and remove deleted cards when returning from detail', async () => {
    news.mockResolvedValueOnce({ items: [card] }).mockResolvedValueOnce({ items: [{ ...card, preview: '편집됨', likeCount: 3 }] })
      .mockResolvedValue({ items: [] })
    open('/following')
    fireEvent.click(await screen.findByText(post.body))
    await screen.findByRole('button', { name: '좋아요 2' })
    fireEvent.click(await screen.findByRole('link', { name: '목록으로' }))
    await screen.findByText('편집됨')
    expect(screen.getByLabelText('좋아요 3')).toBeTruthy()
    fireEvent.click(screen.getByText('편집됨'))
    fireEvent.click(await screen.findByRole('link', { name: '목록으로' }))
    await screen.findByText('아직 소식이 없습니다')
    expect(screen.queryByText('편집됨')).toBeNull()
  })

  it('should discard late account and predeletion responses when changing users or deleting a post', async () => {
    const old = deferred<posts.FollowingPosts>()
    const stale = deferred<posts.FollowingPosts>()
    news.mockReturnValueOnce(old.promise).mockResolvedValueOnce({ items: [{ ...card, preview: '새 계정' }] })
      .mockReturnValueOnce(stale.promise).mockResolvedValue({ items: [] })
    open('/following')
    await waitFor(() => expect(news).toHaveBeenCalledTimes(1))
    act(() => client.setQueryData(['me'], { ...member, id: 2 }))
    await screen.findByText('새 계정')
    await act(async () => old.finish({ items: [card] }))
    expect(screen.queryByText(post.body)).toBeNull()
    act(() => { void client.refetchQueries({ type: 'active' }) })
    await waitFor(() => expect(news).toHaveBeenCalledTimes(3))
    fireEvent.click(screen.getByText('새 계정'))
    detail.mockRejectedValue(missing)
    fireEvent.click(await screen.findByRole('link', { name: '목록으로' }))
    await screen.findByText('아직 소식이 없습니다')
    await act(async () => stale.finish({ items: [card] }))
    expect(screen.queryByText(post.body)).toBeNull()
  })

  it('should show independent empty news or real cards when the channel list is empty or fails', async () => {
    news.mockResolvedValueOnce({ items: [] })
    open('/following')
    await screen.findByText('팔로우한 채널이 없습니다.')
    expect(await screen.findByText('아직 소식이 없습니다')).toBeTruthy()
    expect(screen.getByText('아직 동영상이 없습니다')).toBeTruthy()
    cleanup()
    vi.mocked(fetchFollowing).mockRejectedValue(failure)
    open('/following')
    expect(await screen.findByText(post.body)).toBeTruthy()
    expect(news).toHaveBeenCalledTimes(2)
  })

  it('should redirect to login when the news request returns 401', async () => {
    news.mockRejectedValue(new ApiError(401, null))
    open('/following')
    expect(await screen.findByText('로그인 화면')).toBeTruthy()
  })

  it('should retry only news and keep live video offline and category views usable when news alone fails', async () => {
    news.mockRejectedValueOnce(failure)
    const row = { channelId: 1, name: '방송중', live: true, title: '방송', profileImage: null, previewImage: null }
    vi.mocked(fetchFollowing).mockResolvedValue({ items: [row, { ...row, channelId: 2, live: false, name: '휴식중' }], hasMore: false })
    open('/following')
    const region = await screen.findByRole('region', { name: '최근 소식' })
    const retry = await within(region).findByRole('button', { name: '다시 시도' })
    expect(screen.getByText('방송중')).toBeTruthy()
    expect(screen.getByText('휴식중')).toBeTruthy()
    expect(await screen.findByText('아직 동영상이 없습니다')).toBeTruthy()
    fireEvent.click(retry)
    expect(await screen.findByText(post.body)).toBeTruthy()
    expect(fetchFollowing).toHaveBeenCalledTimes(1)
    await click('카테고리')
    expect(await screen.findByText('카테고리 목록 보기')).toBeTruthy()
  })
})

describe('PostEditor', () => {
  it('should submit the displayed version and refresh the edited text when the owner saves a revision', async () => {
    list.mockResolvedValueOnce(page()).mockResolvedValue(page({ ...post, body: '새 글', version: 2 }))
    open()
    await click('수정')
    fireEvent.change(screen.getByDisplayValue(post.body), { target: { value: '새 글' } })
    await click('저장')
    expect(await screen.findByText('새 글')).toBeTruthy()
    expect(posts.editPost).toHaveBeenCalledWith(3, { body: '새 글', version: 1 })
    expect(screen.queryByDisplayValue('새 글')).toBeNull()
  })

  it('should reuse the key only for an uncertain retry when input changes or a new submission follows success', async () => {
    create.mockRejectedValueOnce(failure).mockRejectedValueOnce(failure)
    await editor()
    await submitDraft()
    await click('등록')
    await waitFor(() => expect(create).toHaveBeenCalledTimes(2))
    const first = create.mock.calls[0][1]
    expect(first).toMatch(/^[0-9a-f-]{36}$/)
    expect(create.mock.calls[1]).toEqual(['내 입력', first])
    await waitFor(() => expect((btn('등록') as HTMLButtonElement).disabled).toBe(false))
    type('다른 글')
    await click('등록')
    await waitFor(() => expect(input()).toBe(''))
    type('다른 글')
    await click('등록')
    await waitFor(() => expect(create).toHaveBeenCalledTimes(4))
    expect(new Set(create.mock.calls.map(([, key]) => key)).size).toBe(3)
  })

  it('should discard the draft and key when navigating away or reloading after an uncertain result', async () => {
    create.mockRejectedValue(failure)
    await editor()
    await submitDraft()
    fireEvent.click(screen.getByText('나가기'))
    fireEvent.click(screen.getByText('관리로'))
    await screen.findByRole('textbox')
    expect(input()).toBe('')
    type('내 입력')
    await submitDraft()
    cleanup()
    open()
    await screen.findByRole('textbox')
    expect(input()).toBe('')
    type('내 입력')
    await submitDraft()
    expect(new Set(create.mock.calls.map(([, key]) => key)).size).toBe(3)
  })

  it('should retain input and show the reason when creating or editing empty or oversized text', async () => {
    for (const value of ['  ', '한'.repeat(2001)]) {
      open()
      await screen.findByText(post.body)
      type(value)
      await click('등록')
      expect((await screen.findByRole('alert')).textContent).toMatch(/1.*2,?000|내용/)
      expect(input()).toBe(value)
      cleanup()
      open()
      await click('수정')
      fireEvent.change(screen.getByDisplayValue(post.body), { target: { value } })
      await click('저장')
      expect((await screen.findByRole('alert')).textContent).toMatch(/1.*2,?000|내용/)
      expect((screen.getAllByRole('textbox')[1] as HTMLTextAreaElement).value).toBe(value)
      cleanup()
    }
  })

  it('should retain input and show the reason without saving when creating or editing text with only invisible characters', async () => {
    const value = '\u200B\u3164'
    open()
    await screen.findByText(post.body)
    type(value)
    await click('등록')
    expect((await screen.findByRole('alert')).textContent).toBe('내용을 1~2,000자로 입력해 주세요')
    expect(input()).toBe(value)
    expect(create).not.toHaveBeenCalled()
    cleanup()
    open()
    await click('수정')
    fireEvent.change(screen.getByDisplayValue(post.body), { target: { value } })
    await click('저장')
    expect((await screen.findByRole('alert')).textContent).toBe('내용을 1~2,000자로 입력해 주세요')
    expect((screen.getAllByRole('textbox')[1] as HTMLTextAreaElement).value).toBe(value)
    expect(posts.editPost).not.toHaveBeenCalled()
  })

  it('should show the latest post alongside the draft when saving conflicts', async () => {
    vi.mocked(posts.editPost).mockRejectedValue(new ApiError(409, { message: '다른 창에서 수정했습니다' }))
    detail.mockResolvedValue({ ...post, version: 2, body: '최신 글' })
    open()
    await click('수정')
    fireEvent.change(screen.getByDisplayValue(post.body), { target: { value: '내 수정' } })
    await click('저장')
    expect(await screen.findByText(/최신 글/)).toBeTruthy()
    expect(screen.getByDisplayValue('내 수정')).toBeTruthy()
  })
})

describe('CommunityPostPage', () => {
  it('should hide the body and show the deleted notice and return link when a deferred delete is released with 204 after opening its detail and the detail refetch returns 503', async () => {
    const pending = deferred<void>()
    vi.mocked(posts.deletePost).mockReturnValueOnce(pending.promise)
    detail.mockResolvedValueOnce(post).mockRejectedValueOnce(failure)
    open()
    await click('삭제')
    await click('삭제 확인')
    await waitFor(() => expect(posts.deletePost).toHaveBeenCalledWith(post.id))
    fireEvent.click(screen.getByRole('link', { name: post.body }))
    await waitFor(() => expect(detail).toHaveBeenCalledTimes(1))
    await screen.findByText(post.body)
    await act(async () => pending.finish(undefined))
    await waitFor(() => expect(detail).toHaveBeenCalledTimes(2))
    await waitFor(() => expect(client.isFetching()).toBe(0))
    expect(await screen.findByText('삭제된 게시글입니다')).toBeTruthy()
    expect(screen.queryByText(post.body)).toBeNull()
    expect(screen.queryByRole('button', { name: /좋아요/ })).toBeNull()
    expect(screen.getByRole('link', { name: '목록으로' }).getAttribute('href')).toBe('/me?tab=커뮤니티')
  })

  it('should clear content and link back to the list or home when a card or direct address points to a deleted post', async () => {
    detail.mockRejectedValue(missing)
    open('/following')
    fireEvent.click(await screen.findByText(post.body))
    await screen.findByText(/삭제된 게시글/)
    expect(screen.queryByText(post.body)).toBeNull()
    expect(screen.getByRole('link', { name: '목록으로' }).getAttribute('href')).toBe('/following')
    cleanup()
    open('/posts/3')
    await screen.findByText(/삭제된 게시글/)
    expect(screen.getByRole('link', { name: '홈으로' }).getAttribute('href')).toBe('/')
  })
})
