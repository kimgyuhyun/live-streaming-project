import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client.ts'
import { fetchFollowStatus } from '../api/follows.ts'
import { fetchChannelVideos, fetchVideo, type VideoDetail } from '../api/videos.ts'
import ChannelVideos from '../components/ChannelVideos.tsx'
import VideoPage from './VideoPage.tsx'

vi.mock('../api/videos.ts')
vi.mock('../api/follows.ts')

const detail: VideoDetail = {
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
  vi.mocked(fetchVideo).mockResolvedValue(detail)
  vi.mocked(fetchFollowStatus).mockRejectedValue(new ApiError(401, {}))
  vi.stubGlobal('fetch', vi.fn())
})
afterEach(() => {
  cleanup()
  vi.resetAllMocks()
  vi.unstubAllGlobals()
})

describe('VideoPage', () => {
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
  it('should expand four to eight then twenty and load the next page in place without sorting controls when an offline channel has twenty one replays', async () => {
    const items = Array.from({ length: 21 }, (_, i) => ({ ...detail.video, id: i + 1, title: '영상' + (i + 1) }))
    vi.mocked(fetchChannelVideos).mockResolvedValueOnce({ items: items.slice(0, 20), hasMore: true })
      .mockResolvedValueOnce({ items: items.slice(20), hasMore: false })
    openPage('/channels/9')
    await screen.findByText('영상1')
    expect(screen.getAllByRole('article')).toHaveLength(4)
    expect(screen.queryByText(/인기순|최신순/)).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: '더보기' }))
    expect(screen.getAllByRole('article')).toHaveLength(8)
    fireEvent.click(screen.getByRole('button', { name: '전체보기' }))
    expect(screen.getAllByRole('article')).toHaveLength(20)
    fireEvent.click(screen.getByRole('button', { name: '더보기' }))
    await screen.findByText('영상21')
    expect(screen.getAllByRole('article')).toHaveLength(21)
    expect(fetchChannelVideos).toHaveBeenLastCalledWith(9, 20)
    expect(screen.getByText('영상21').closest('a')?.getAttribute('href')).toBe('/videos/21')
  })
})
