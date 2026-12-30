import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchChannelVideos, fetchFollowingVideos, fetchVideos, type VideoItem } from '../api/videos.ts'
import { fetchMyChannel } from '../api/channels.ts'
import { ApiError } from '../api/client.ts'
import ChannelVideos from '../components/ChannelVideos.tsx'
import FollowingPage from './FollowingPage.tsx'
import LivesPage from './LivesPage.tsx'
import MyChannelPage from './MyChannelPage.tsx'

vi.mock('../api/community.ts', () => ({ fetchFollowingPosts: async () => ({ items: [] }) }))
vi.mock('../api/videos.ts', () => ({
  fetchChannelVideos: vi.fn(), fetchVideos: vi.fn(), fetchFollowingVideos: vi.fn(),
}))
vi.mock('../api/categories.ts', () => ({ fetchCategories: async () => [{ id: 2, name: '게임' }] }))
vi.mock('../api/broadcasts.ts', () => ({
  fetchBroadcasts: async () => ({ items: [], hasMore: false }),
  fetchBroadcastExplore: async () => ({ items: [], hasMore: false }),
}))
vi.mock('../api/members.ts', () => ({
  fetchMe: async () => ({ id: 1, nickname: '하늘', role: 'STREAMER' }),
}))
vi.mock('../api/channels.ts', () => ({
  fetchMyChannel: vi.fn(async () => ({
    id: 7, name: '하늘', title: '방송', tags: [], links: [], images: {}, followerCount: 0,
  })),
}))
vi.mock('../api/follows.ts', () => ({
  fetchFollowing: async () => ({
    items: [{ channelId: 7, name: '하늘', title: '방송', live: true }], hasMore: false,
  }),
}))

function video(id: number): VideoItem {
  return {
    id, title: '영상' + id, channel: { id: 7, name: '하늘', profileImage: null },
    kind: 'REPLAY', views: id === 9 ? 8 : 3, tags: [], imageName: null,
    publishedAt: '2026-12-01T00:00:00Z', durationSeconds: 600, partial: false, liveViewers: 25,
  }
}

function page(ids: number[], hasMore = false) {
  return { items: ids.map(video), hasMore }
}

const twenty = Array.from({ length: 20 }, (_, index) => 21 - index)
const fetchers = [fetchChannelVideos, fetchVideos, fetchFollowingVideos]

function open(element: React.ReactElement) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter>{element}</MemoryRouter>
    </QueryClientProvider>,
  )
}

function titles() {
  return screen.getAllByText(/^영상\d+$/).map((item) => item.textContent)
}

async function openVideos(name: string) {
  fireEvent.click(await screen.findByRole('tab', { name }))
}

beforeEach(() => {
  for (const fetcher of fetchers) vi.mocked(fetcher).mockResolvedValue(page([]))
})

describe('MyChannelPage', () => {
  it('should retry the channel lookup and show its videos when the first channel request fails with 503 before a video list can load', async () => {
    vi.mocked(fetchMyChannel).mockRejectedValueOnce(new ApiError(503, null))
    vi.mocked(fetchChannelVideos).mockResolvedValueOnce(page([1]))
    open(<MyChannelPage />)
    await openVideos('동영상')
    fireEvent.click(await screen.findByRole('button', { name: '다시 시도' }))
    expect(await screen.findByText('영상1')).toBeDefined()
    expect(fetchMyChannel).toHaveBeenCalledTimes(2)
  })
})

afterEach(() => {
  cleanup()
  vi.resetAllMocks()
})

describe('ChannelVideos', () => {
  it('should show four then eight then nine in place sorted by views with newest first on ties when popular is selected for nine public videos', async () => {
    const order = [9, 8, 7, 6, 5, 4, 3, 2, 1]
    vi.mocked(fetchChannelVideos).mockResolvedValueOnce(page([1, 2, 3, 4, 5, 6, 7, 8, 9]))
      .mockResolvedValueOnce(page(order))
    open(<ChannelVideos channelId={7} />)
    await screen.findByText('영상1')
    fireEvent.click(screen.getByRole('button', { name: '인기순' }))
    await screen.findByText('영상9')
    expect(fetchChannelVideos).toHaveBeenLastCalledWith(7, 0, 'popular')
    expect(titles()).toEqual(['영상9', '영상8', '영상7', '영상6'])
    fireEvent.click(screen.getByRole('button', { name: '더보기' }))
    expect(titles()).toEqual(['영상9', '영상8', '영상7', '영상6', '영상5', '영상4', '영상3', '영상2'])
    fireEvent.click(screen.getByRole('button', { name: '전체보기' }))
    expect(titles()).toEqual(['영상9', '영상8', '영상7', '영상6', '영상5', '영상4', '영상3', '영상2', '영상1'])
  })

  it('should show 아직 동영상이 없습니다 in each video section when channel following lives and my channel have no public videos', async () => {
    for (const element of [<ChannelVideos key="channel" channelId={7} />, <FollowingPage key="following" />, <LivesPage key="all" />, <MyChannelPage key="mine" />]) {
      open(element)
      if (element.type === LivesPage || element.type === MyChannelPage) await openVideos('동영상')
      expect(await screen.findByText('아직 동영상이 없습니다')).toBeDefined()
      cleanup()
    }
  })
})

describe('LivesPage', () => {
  it('should retain all twenty titles and append only the twenty first when the next page arrives', async () => {
    vi.mocked(fetchVideos).mockResolvedValueOnce(page(twenty, true)).mockResolvedValueOnce(page([1]))
    open(<LivesPage />)
    await openVideos('동영상')
    await screen.findByText('영상21')
    expect(titles()).toEqual(twenty.map((id) => `영상${id}`))
    fireEvent.click(screen.getByRole('button', { name: '더보기' }))
    await screen.findByText('영상1')
    expect(titles()).toEqual([...twenty.map((id) => `영상${id}`), '영상1'])
  })

  it('should reset pagination and show only matching videos in popularity order when category and sort change', async () => {
    vi.mocked(fetchVideos).mockResolvedValueOnce(page(twenty, true)).mockResolvedValueOnce(page([1]))
      .mockResolvedValueOnce(page([5, 9])).mockResolvedValueOnce(page([9, 5]))
    open(<LivesPage />)
    await openVideos('동영상')
    await screen.findByText('영상21')
    fireEvent.click(screen.getByRole('button', { name: '더보기' }))
    await screen.findByText('영상1')
    fireEvent.change(screen.getByRole('combobox', { name: '카테고리' }), { target: { value: '2' } })
    await screen.findByText('영상5')
    expect(fetchVideos).toHaveBeenLastCalledWith({ categoryId: 2, sort: 'latest', offset: 0 })
    fireEvent.click(screen.getByRole('button', { name: '인기순' }))
    await screen.findByText('영상9')
    expect(fetchVideos).toHaveBeenLastCalledWith({ categoryId: 2, sort: 'popular', offset: 0 })
    expect(titles()).toEqual(['영상9', '영상5'])
  })

  it('should isolate the error and reload only the failed section when each of the four video lists fails in turn', async () => {
    for (const [element, fetcher] of [
      [<ChannelVideos key="channel" channelId={7} />, fetchChannelVideos],
      [<FollowingPage key="following" />, fetchFollowingVideos],
      [<LivesPage key="all" />, fetchVideos],
      [<MyChannelPage key="mine" />, fetchChannelVideos],
    ] as const) {
      vi.mocked(fetcher).mockReset().mockRejectedValueOnce(new Error('조회 실패')).mockResolvedValueOnce(page([9]))
      open(element)
      if (element.type === LivesPage || element.type === MyChannelPage) await openVideos('동영상')
      const alert = await screen.findByRole('alert')
      if (element.type === FollowingPage) expect(screen.getByRole('region', { name: '라이브' })).toBeDefined()
      if (element.type === MyChannelPage) expect(screen.getByText('하늘')).toBeDefined()
      fireEvent.click(within(alert).getByRole('button', { name: '다시 시도' }))
      expect(await screen.findByText('영상9')).toBeDefined()
      expect(fetcher).toHaveBeenCalledTimes(2)
      cleanup()
    }
  })
})

describe('FollowingPage', () => {
  it('should show the newest five on 전체 and all six on 최근 동영상 excluding unfollowed channels when six followed videos exist', async () => {
    vi.mocked(fetchFollowingVideos).mockResolvedValue(page([6, 5, 4, 3, 2, 1]))
    open(<FollowingPage />)
    await screen.findByText('영상6')
    expect(fetchFollowingVideos).toHaveBeenCalledWith(0)
    expect(titles()).toEqual(['영상6', '영상5', '영상4', '영상3', '영상2'])
    fireEvent.click(screen.getByRole('button', { name: '최근 동영상' }))
    await screen.findByText('영상1')
    expect(titles()).toEqual(['영상6', '영상5', '영상4', '영상3', '영상2', '영상1'])
  })
})

describe('MyChannelPage', () => {
  it('should show only my public videos in pages of twenty when my channel has twenty one public and one private video', async () => {
    vi.mocked(fetchChannelVideos).mockResolvedValueOnce(page(twenty, true)).mockResolvedValueOnce(page([1]))
    open(<MyChannelPage />)
    await openVideos('동영상')
    await screen.findByText('영상21')
    expect(fetchChannelVideos).toHaveBeenCalledWith(7, 0, 'latest')
    expect(titles()).toHaveLength(20)
    fireEvent.click(screen.getByRole('button', { name: '더보기' }))
    await screen.findByText('영상1')
    expect(fetchChannelVideos).toHaveBeenLastCalledWith(7, 20, 'latest')
    expect(titles()).toHaveLength(21)
    expect(screen.queryByText('영상22')).toBeNull()
  })
})
