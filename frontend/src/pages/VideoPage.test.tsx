import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client.ts'
import { fetchFollowStatus } from '../api/follows.ts'
import { fetchChannelVideos, fetchVideo, recordView, type VideoDetail } from '../api/videos.ts'
import ChannelVideos from '../components/ChannelVideos.tsx'
import VideoPage from './VideoPage.tsx'

import { fetchReplayChat, type ReplayChatPage } from '../api/replayChat.ts'

vi.mock('../api/videoComments.ts', () => ({
  fetchComments: async () => ({ items: [], nextCursor: null, canWrite: false, restrictionMessage: null }),
}))
vi.mock('../api/replayChat.ts')
vi.mock('../api/videos.ts')
vi.mock('../api/follows.ts')

const detail: VideoDetail & { resumeSeconds: number } = {
  resumeSeconds: 0,
  video: {
    id: 12, channel: { id: 9, name: '테스트채널', profileImage: null },
    title: '방송 다시보기', kind: 'REPLAY', durationSeconds: 120, views: 0,
    publishedAt: '2026-12-27T01:00:00Z', tags: ['시연'], imageName: 'abcdefghijklmnopqrstuv.jpg',
    partial: true, liveViewers: null,
  },
  category: { id: 2, name: '배틀그라운드' },
  playbackUrl: 'https://example.test/object?first', expiresAt: '2026-12-27T02:00:00Z',
}

function openPage(path = '/videos/12') {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route path="/videos/:videoId" element={<VideoPage />} />
          <Route path="/channels/9" element={<ChannelVideos {...{ channelId: 9 }} />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  vi.mocked(fetchReplayChat).mockResolvedValue({ items: [], untilMs: 60000, hasAny: false })
  vi.mocked(recordView).mockResolvedValue(undefined)
  vi.mocked(fetchVideo).mockResolvedValue(detail)
  vi.mocked(fetchFollowStatus).mockRejectedValue(new ApiError(401, {}))
  vi.stubGlobal('fetch', vi.fn())
})
afterEach(() => {
  cleanup()
  vi.resetAllMocks()
  vi.unstubAllGlobals()
})

// jsdom은 배치를 계산하지 않는다. 보이는 높이는 100, 한 줄은 20으로 정해 준다
function withLayout(list: HTMLElement) {
  Object.defineProperty(list, 'clientHeight', { configurable: true, get: () => 100 })
  Object.defineProperty(list, 'scrollHeight', { configurable: true, get: () => list.children.length * 20 })
  return list
}

function scrollTo(list: HTMLElement, top: number) {
  list.scrollTop = top
  fireEvent.scroll(list)
}

describe('ReplayChat scroll', () => {
  // 1초에 한 글
  function lines(from: number, count: number) {
    return Array.from({ length: count }, (_, i) => ({
      id: `c${from + i}`, atMs: (from + i) * 1000, type: 'CHAT' as const, nickname: '시청자', text: `글 ${from + i}`, badge: null, amount: null,
    }))
  }

  async function playFilledReplay() {
    vi.mocked(fetchReplayChat).mockResolvedValueOnce({ items: lines(0, 60), untilMs: 60000, hasAny: true })
    openPage()
    await screen.findByText('방송 다시보기')
    const video = document.querySelector('video')!
    fireEvent.loadedMetadata(video)
    const list = withLayout((await screen.findByText('글 0')).closest('div')!)
    fireEvent.play(video)
    fireEvent.timeUpdate(video, { target: { currentTime: 39 } })
    expect(list.children).toHaveLength(40)
    return { video, list }
  }

  it('should follow replay chat when the list is near the bottom', async () => {
    const { video, list } = await playFilledReplay()
    scrollTo(list, 680)

    fireEvent.timeUpdate(video, { target: { currentTime: 40 } })

    expect(list.scrollTop).toBe(820)
  })

  it('should keep the replay chat position when playback adds a message while reading older messages', async () => {
    const { video, list } = await playFilledReplay()
    scrollTo(list, 300)

    fireEvent.timeUpdate(video, { target: { currentTime: 40 } })

    expect(list.children).toHaveLength(41)
    expect(list.scrollTop).toBe(300)
  })

  it('should show the bottom of the replay chat after seeking while reading older messages', async () => {
    const { video, list } = await playFilledReplay()
    scrollTo(list, 300)
    vi.mocked(fetchReplayChat).mockResolvedValueOnce({ items: lines(70, 50), untilMs: 180000, hasAny: true })

    fireEvent.seeked(video, { target: { currentTime: 119 } })

    await screen.findByText('글 119')
    expect(list.children).toHaveLength(50)
    expect(list.scrollTop).toBe(1000)
  })

  it('should show the bottom of the replay chat after retrying while reading older messages', async () => {
    const { video, list } = await playFilledReplay()
    vi.mocked(fetchReplayChat).mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValueOnce({ items: lines(0, 50), untilMs: 180000, hasAny: true })
    fireEvent.timeUpdate(video, { target: { currentTime: 49 } })
    await screen.findByText('채팅을 불러오지 못했습니다')
    scrollTo(list, 300)

    fireEvent.click(screen.getByRole('button', { name: '다시 시도' }))

    await waitFor(() => expect(screen.queryByText('채팅을 불러오지 못했습니다')).toBeNull())
    await waitFor(() => expect(list.scrollTop).toBe(1000))
  })
})

describe('VideoPage', () => {
  const page: ReplayChatPage = {
    items: [
      { id: 'c1-0', atMs: 1000, type: 'CHAT', nickname: '시청자', text: '첫 글', badge: null, amount: null },
      { id: 'd1', atMs: 2000, type: 'DONATION', nickname: '후원자', text: '응원', badge: null, amount: 500 },
    ],
    untilMs: 60000, hasAny: true,
  }

  async function player() {
    openPage()
    await screen.findByText('방송 다시보기')
    const video = document.querySelector('video')!
    fireEvent.loadedMetadata(video)
    await waitFor(() => expect(fetchReplayChat).toHaveBeenCalledWith(12, 0, true, expect.any(AbortSignal)))
    return video
  }

  it('should show chat and donations at playback time and freeze them while paused', async () => {
    vi.mocked(fetchReplayChat).mockResolvedValue(page)
    const video = await player()
    fireEvent.play(video)
    fireEvent.timeUpdate(video, { target: { currentTime: 1 } })
    await screen.findByText('첫 글')
    expect(screen.queryByText('응원')).toBeNull()
    fireEvent.pause(video)
    fireEvent.timeUpdate(video, { target: { currentTime: 2 } })
    expect(screen.queryByText('응원')).toBeNull()
    fireEvent.play(video)
    await screen.findByText('응원')
    expect(screen.getByText(/500/)).toBeTruthy()
  })

  it('should replace history on forward and backward seeks and ignore stale responses', async () => {
    let finish!: (value: ReplayChatPage) => void
    vi.mocked(fetchReplayChat).mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
      .mockResolvedValueOnce({ ...page, items: [page.items[1]], untilMs: 120000 })
      .mockResolvedValueOnce({ ...page, items: [page.items[0]] })
    const video = await player()
    fireEvent.seeked(video, { target: { currentTime: 60 } })
    await screen.findByText('응원')
    expect(fetchReplayChat).toHaveBeenLastCalledWith(12, 60000, true, expect.any(AbortSignal))
    await act(async () => finish(page))
    expect(screen.queryByText('첫 글')).toBeNull()
    fireEvent.seeked(video, { target: { currentTime: 1 } })
    await screen.findByText('첫 글')
    expect(screen.queryByText('응원')).toBeNull()
    expect(fetchReplayChat).toHaveBeenLastCalledWith(12, 1000, true, expect.any(AbortSignal))
  })

  it('should keep visible chat on failure and retry from the current position with history', async () => {
    vi.mocked(fetchReplayChat).mockResolvedValueOnce(page).mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValueOnce({ ...page, untilMs: 120000 })
    const video = await player()
    fireEvent.play(video)
    fireEvent.timeUpdate(video, { target: { currentTime: 46 } })
    await screen.findByText('채팅을 불러오지 못했습니다')
    expect(screen.getByText('첫 글')).toBeTruthy()
    expect(fetchReplayChat).toHaveBeenLastCalledWith(12, 60000, false, expect.any(AbortSignal))
    fireEvent.timeUpdate(video, { target: { currentTime: 50 } })
    fireEvent.click(screen.getByRole('button', { name: '다시 시도' }))
    await waitFor(() => expect(screen.queryByText('채팅을 불러오지 못했습니다')).toBeNull())
    expect(fetchReplayChat).toHaveBeenLastCalledWith(12, 50000, true, expect.any(AbortSignal))
    expect(screen.getAllByText('첫 글')).toHaveLength(1)
  })

  it('should show an empty state for empty replays and omit chat for uploads', async () => {
    await player()
    await screen.findByText('채팅이 없습니다')
    cleanup()
    vi.mocked(fetchReplayChat).mockClear()
    vi.mocked(fetchVideo).mockResolvedValue({ ...detail, video: { ...detail.video, kind: 'UPLOAD' } })
    openPage()
    await screen.findByText('방송 다시보기')
    fireEvent.loadedMetadata(document.querySelector('video')!)
    expect(screen.queryByText('채팅이 없습니다')).toBeNull()
    expect(fetchReplayChat).not.toHaveBeenCalled()
  })
  it('should renew again at thirty seconds when the first expiry occurs at ninety seconds and the paused replacement seeks to twenty before playback resumes to thirty and another expiry is triggered after one hour', async () => {
    vi.mocked(fetchVideo).mockResolvedValueOnce(detail)
      .mockResolvedValueOnce({ ...detail, playbackUrl: 'https://example.test/second', expiresAt: '2026-12-27T03:00:00Z' })
      .mockResolvedValueOnce({ ...detail, playbackUrl: 'https://example.test/third', expiresAt: '2026-12-27T04:00:00Z' })
    openPage()
    await screen.findByText('방송 다시보기')
    const first = document.querySelector('video')!
    first.currentTime = 90
    fireEvent.error(first)
    await waitFor(() => expect(document.querySelector('video')!.src).toBe('https://example.test/second'))
    const second = document.querySelector('video')!
    fireEvent.loadedMetadata(second)
    expect(second.currentTime).toBe(90)
    second.currentTime = 20
    fireEvent.seeked(second)
    fireEvent.playing(second)
    second.currentTime = 30
    fireEvent.timeUpdate(second)
    fireEvent.pause(second)
    fireEvent.error(second)
    await waitFor(() => expect(document.querySelector('video')?.src).toBe('https://example.test/third'))
    const third = document.querySelector('video')!
    fireEvent.loadedMetadata(third)
    expect(third.currentTime).toBe(30)
    expect(fetchVideo).toHaveBeenCalledTimes(3)
  })

  it('should preserve playback at ninety seconds when onlineManager switches offline then online without a media error and the reconnect fetch settles', async () => {
    vi.mocked(fetchVideo).mockResolvedValueOnce(detail).mockResolvedValueOnce({ ...detail, playbackUrl: 'https://example.test/reconnect' })
    openPage()
    await screen.findByText('방송 다시보기')
    const player = document.querySelector('video')!
    player.currentTime = 90
    fireEvent.playing(player)
    await act(async () => {
      onlineManager.setOnline(false)
      onlineManager.setOnline(true)
    })
    expect(onlineManager.isOnline()).toBe(true)
    expect(fetchVideo).toHaveBeenCalledTimes(1)
    expect(document.querySelector('video')).toBe(player)
    expect(player.currentTime).toBe(90)
  })

  it('should renew again at ninety seconds when playback recovers after an expiry at twenty seconds then advances and the second signed link expires after another hour', async () => {
    vi.mocked(fetchVideo).mockResolvedValueOnce(detail)
      .mockResolvedValueOnce({ ...detail, playbackUrl: 'https://example.test/second', expiresAt: '2026-12-27T03:00:00Z' })
      .mockResolvedValueOnce({ ...detail, playbackUrl: 'https://example.test/third', expiresAt: '2026-12-27T04:00:00Z' })
    openPage()
    await screen.findByText('방송 다시보기')
    const first = document.querySelector('video')!
    first.currentTime = 20
    fireEvent.error(first)
    await waitFor(() => expect(document.querySelector('video')!.src).toBe('https://example.test/second'))
    const second = document.querySelector('video')!
    fireEvent.loadedMetadata(second)
    expect(second.currentTime).toBe(20)
    fireEvent.playing(second)
    second.currentTime = 90
    fireEvent.timeUpdate(second)
    fireEvent.pause(second)
    fireEvent.error(second)
    await waitFor(() => expect(document.querySelector('video')?.src).toBe('https://example.test/third'))
    const third = document.querySelector('video')!
    fireEvent.loadedMetadata(third)
    expect(third.currentTime).toBe(90)
    expect(fetchVideo).toHaveBeenCalledTimes(3)
  })

  it('should show title duration tags thumbnail and an anonymous player with seek controls when a two minute AUTO replay becomes ready', async () => {
    openPage()
    await screen.findByText('방송 다시보기')
    const video = document.querySelector('video')!
    expect(fetchVideo).toHaveBeenCalledWith(12)
    expect(video.src).toBe(detail.playbackUrl)
    expect(video.controls).toBe(true)
    expect(video.poster).toContain('/video-images/abcdefghijklmnopqrstuv.jpg')
    expect(screen.getByText('02:00')).toBeDefined()
    expect(screen.getByText('시연')).toBeDefined()
    expect(screen.getByText('방송의 일부만 저장되었습니다')).toBeDefined()
  })

  it('should show channel follow controls metadata and zero views without live tracking when a replay opens', async () => {
    openPage()
    await screen.findByRole('button', { name: '팔로우' })
    expect(screen.getByRole('link', { name: /테스트채널/ }).getAttribute('href')).toBe('/channels/9')
    expect(screen.getByText('배틀그라운드')).toBeDefined()
    expect(screen.getByText(/조회수 0회/)).toBeDefined()
    expect(screen.getByText(/2026\.12\.27/)).toBeDefined()
    fireEvent.play(document.querySelector('video')!)
    expect(fetch).not.toHaveBeenCalled()
  })

  it('should renew the link once and resume at the previous position when playback expires', async () => {
    vi.mocked(fetchVideo).mockResolvedValueOnce(detail).mockResolvedValueOnce({ ...detail, playbackUrl: 'https://example.test/second' })
    openPage()
    await screen.findByText('방송 다시보기')
    const player = document.querySelector('video')!
    player.currentTime = 37
    fireEvent.error(player)
    await waitFor(() => expect(document.querySelector('video')!.src).toBe('https://example.test/second'))
    const renewed = document.querySelector('video')!
    renewed.currentTime = 0
    fireEvent.loadedMetadata(renewed)
    expect(renewed.currentTime).toBe(37)
    fireEvent.error(renewed)
    expect(await screen.findByRole('button', { name: '다시 시도' })).toBeDefined()
    expect(fetchVideo).toHaveBeenCalledTimes(2)
  })

  it('should show the unavailable message on 404 or the cause and 다시 시도 without looping when renewal or renewed playback fails', async () => {
    vi.mocked(fetchVideo).mockResolvedValueOnce(detail).mockRejectedValueOnce(new ApiError(503, { message: '저장소 오류' }))
      .mockRejectedValueOnce(new ApiError(404, {}))
    openPage()
    await screen.findByText('방송 다시보기')
    fireEvent.error(document.querySelector('video')!)
    await screen.findByText('저장소 오류')
    fireEvent.click(screen.getByRole('button', { name: '다시 시도' }))
    expect(await screen.findByText('볼 수 없는 동영상입니다')).toBeDefined()
    expect(fetchVideo).toHaveBeenCalledTimes(3)
  })
})

describe('ChannelVideos', () => {
  it('should show each video once when a new replay is published after the first twenty load and the next offset returns the previous last item again', async () => {
    const items = Array.from({ length: 21 }, (_, i) => ({ ...detail.video, id: 21 - i, title: '영상' + (21 - i) }))
    vi.mocked(fetchChannelVideos).mockResolvedValueOnce({ items: items.slice(0, 20), hasMore: true })
      .mockResolvedValueOnce({ items: items.slice(19), hasMore: false })
    openPage('/channels/9')
    await screen.findByText('영상21')
    fireEvent.click(screen.getByRole('button', { name: '더보기' }))
    fireEvent.click(screen.getByRole('button', { name: '전체보기' }))
    fireEvent.click(screen.getByRole('button', { name: '더보기' }))
    await screen.findByText('영상1')
    expect(fetchChannelVideos).toHaveBeenLastCalledWith(9, 20, 'latest')
    expect(screen.getAllByText('영상2')).toHaveLength(1)
    expect(screen.getAllByRole('article')).toHaveLength(21)
  })

  it('should expand four to eight then twenty and load the next page in place without sorting controls when an offline channel has twenty one replays', async () => {
    const items = Array.from({ length: 21 }, (_, i) => ({ ...detail.video, id: i + 1, title: '영상' + (i + 1) }))
    vi.mocked(fetchChannelVideos).mockResolvedValueOnce({ items: items.slice(0, 20), hasMore: true })
      .mockResolvedValueOnce({ items: items.slice(20), hasMore: false })
    openPage('/channels/9')
    await screen.findByText('영상1')
    expect(screen.getAllByRole('article')).toHaveLength(4)
    expect(screen.getByRole('button', { name: '최신순' })).toBeDefined()
    expect(screen.getByRole('button', { name: '인기순' })).toBeDefined()
    fireEvent.click(screen.getByRole('button', { name: '더보기' }))
    expect(screen.getAllByRole('article')).toHaveLength(8)
    fireEvent.click(screen.getByRole('button', { name: '전체보기' }))
    expect(screen.getAllByRole('article')).toHaveLength(20)
    fireEvent.click(screen.getByRole('button', { name: '더보기' }))
    await screen.findByText('영상21')
    expect(screen.getAllByRole('article')).toHaveLength(21)
    expect(fetchChannelVideos).toHaveBeenLastCalledWith(9, 20, 'latest')
    expect(screen.getByText('영상21').closest('a')?.getAttribute('href')).toBe('/videos/21')
  })
})
