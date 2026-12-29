import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { Link, MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { clearHistory, fetchHistory, fetchVideo, recordView, removeHistory, savePosition } from '../api/videos.ts'
import { ApiError } from '../api/client.ts'
import VideoPage from './VideoPage.tsx'
import WatchHistoryPage from './WatchHistoryPage.tsx'

vi.mock('../api/videoComments.ts', () => ({
  fetchComments: async () => ({ items: [], nextCursor: null, canWrite: false, restrictionMessage: null }),
}))
vi.mock('../api/videos.ts', () => ({
  fetchHistory: vi.fn(), fetchVideo: vi.fn(), recordView: vi.fn(), savePosition: vi.fn(),
  clearHistory: vi.fn(), removeHistory: vi.fn(),
}))
vi.mock('../api/follows.ts', () => ({ fetchFollowStatus: async () => ({ following: false, notifying: false }) }))
vi.mock('../api/members.ts', () => ({ fetchMe: async () => ({ id: 1 }) }))

const video = {
  id: 12, channel: { id: 9, name: '하늘', profileImage: null }, title: '시청한 영상',
  kind: 'UPLOAD' as const, durationSeconds: 600, views: 20, publishedAt: '2026-12-01T00:00:00Z',
  tags: [], imageName: null, partial: false, liveViewers: null,
}
const detail = { video, playbackUrl: '/clip.mp4', expiresAt: '2026-12-02T00:00:00Z', category: null, resumeSeconds: 180 }
const history = { items: [{ ...video, watchedAt: '2026-12-01T12:00:00Z', positionSeconds: 180 }], hasMore: false }

function open(path = '/me/history', memberId: number | null = 1) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  if (memberId !== null) client.setQueryData(['me'], { id: memberId })
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[path]}>
        <Link to="/me/history">최근 기록</Link>
        <Routes>
          <Route path="/me/history" element={<WatchHistoryPage />} />
          <Route path="/videos/:videoId" element={<VideoPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return client
}

async function player() {
  await screen.findByText('시청한 영상')
  const element = await waitFor(() => {
    const current = document.querySelector('video')
    if (!current) throw new Error('재생기 준비 중')
    return current
  })
  fireEvent.loadedMetadata(element)
  return element
}

beforeEach(() => {
  localStorage.setItem('viewer-number', 'abcdefghijklmnopqrstuv')
  vi.mocked(fetchHistory).mockResolvedValue(history)
  vi.mocked(fetchVideo).mockResolvedValue(detail)
  vi.mocked(savePosition).mockResolvedValue(undefined)
  vi.mocked(recordView).mockResolvedValue(undefined)
})

afterEach(() => {
  cleanup()
  localStorage.clear()
  vi.useRealTimers()
  vi.resetAllMocks()
})

describe('WatchHistoryPage', () => {
  it('should keep the video deleted when the pause save commits but its response is held through a seek and navigation to history and released after the delete request starts', async () => {
    for (const action of ['시청한 영상 기록 지우기', '모두 지우기']) {
      let stored: number | undefined
      let release!: () => void
      const response = new Promise<void>((resolve) => { release = resolve })
      vi.mocked(savePosition).mockImplementation(async (_, seconds) => {
        stored = seconds
        if (seconds === 180) await response
      })
      const remove = async () => {
        stored = undefined
        vi.mocked(fetchHistory).mockResolvedValue({ items: [], hasMore: false })
      }
      vi.mocked(removeHistory).mockImplementation(remove)
      vi.mocked(clearHistory).mockImplementation(remove)
      vi.mocked(fetchHistory).mockResolvedValue(history)
      open('/videos/12')
      const element = await player()
      await act(async () => { fireEvent.playing(element) })
      fireEvent.pause(element)
      element.currentTime = 300
      fireEvent.seeked(element)
      fireEvent.click(screen.getByRole('link', { name: '최근 기록' }))
      const button = await screen.findByRole('button', { name: action })
      await act(async () => { fireEvent.click(button) })
      await act(async () => { release() })
      await screen.findByText('최근 시청 영상이 없습니다')
      expect(stored).toBeUndefined()
      cleanup()
    }
  })

  it('should hide all previous titles and progress when both member and history refetches return 401 after the initial history has loaded', async () => {
    const client = open()
    await screen.findByText('시청한 영상')
    const unauthorized = new ApiError(401, null)
    vi.mocked(fetchHistory).mockRejectedValue(unauthorized)
    await act(async () => { await client.refetchQueries({ queryKey: ['watchHistory'] }) })
    await screen.findByRole('link', { name: '로그인' })
    expect(screen.queryByText('시청한 영상')).toBeNull()
    expect(screen.queryByRole('progressbar')).toBeNull()
    vi.mocked(fetchHistory).mockResolvedValue(history)
    await act(async () => { await client.refetchQueries({ queryKey: ['watchHistory'] }) })
    await screen.findByText('시청한 영상')
    await act(async () => {
      await client.fetchQuery({ queryKey: ['me'], queryFn: async () => { throw unauthorized } }).catch(() => {})
    })
    expect(await screen.findByRole('link', { name: '로그인' })).toBeDefined()
    expect(screen.queryByText('시청한 영상')).toBeNull()
  })

  it('should show thirty percent and resume at 180 seconds on a second device when a member watched three minutes of a ten minute video', async () => {
    open()
    const title = await screen.findByText('시청한 영상')
    expect(screen.getByRole('progressbar').getAttribute('value')).toBe('30')
    fireEvent.click(title)
    expect((await player()).currentTime).toBe(180)
  })

  it('should resume at 589 seconds but restart at 590 and keep the actual progress bar when a 600 second video has eleven or ten seconds left', async () => {
    for (const [seconds, resume] of [[589, 589], [590, 0]]) {
      vi.mocked(fetchHistory).mockResolvedValueOnce({ ...history, items: [{ ...history.items[0], positionSeconds: seconds }] })
      vi.mocked(fetchVideo).mockResolvedValueOnce({ ...detail, resumeSeconds: resume })
      open()
      const title = await screen.findByText('시청한 영상')
      expect(screen.getByRole('progressbar').getAttribute('value')).toBe(seconds === 589 ? '98.16666666666667' : '98.33333333333333')
      fireEvent.click(title)
      expect((await player()).currentTime).toBe(resume)
      cleanup()
    }
  })

  it('should hide the previous account history and resume position when the active member changes', async () => {
    const client = open()
    await screen.findByText('시청한 영상')
    vi.mocked(fetchHistory).mockResolvedValueOnce({ items: [], hasMore: false })
    act(() => { client.setQueryData(['me'], { id: 2 }) })
    await screen.findByText('최근 시청 영상이 없습니다')
    expect(screen.queryByText('시청한 영상')).toBeNull()
    cleanup()
    const active = open('/videos/12')
    expect((await player()).currentTime).toBe(180)
    vi.mocked(fetchVideo).mockResolvedValueOnce({ ...detail, resumeSeconds: 0 })
    act(() => { active.setQueryData(['me'], { id: 2 }) })
    const next = await player()
    expect(next.currentTime).toBe(0)
    expect(fetchVideo).toHaveBeenCalledTimes(2)
  })
})

describe('VideoPage', () => {
  it('should keep the final seek position when the pause save is held until after the seek and exit saves can finish', async () => {
    open('/videos/12')
    const element = await player()
    await act(async () => { fireEvent.playing(element) })
    let stored = 0
    let release!: () => void
    const paused = new Promise<void>((resolve) => { release = resolve })
    vi.mocked(savePosition).mockImplementation(async (_, seconds) => {
      if (seconds === 180) await paused
      stored = seconds
    })
    fireEvent.pause(element)
    element.currentTime = 300
    fireEvent.seeked(element)
    cleanup()
    await act(async () => { release() })
    expect(stored).toBe(300)
  })

  it('should send one view and save on start at thirty seconds but not twenty nine on pause seek and exit when a member plays a video', async () => {
    open('/videos/12')
    const element = await player()
    vi.useFakeTimers()
    await act(async () => { fireEvent.playing(element) })
    expect(savePosition).toHaveBeenCalledWith(12, 180, 1)
    element.currentTime = 209
    await act(() => vi.advanceTimersByTimeAsync(29000))
    expect(savePosition).toHaveBeenCalledTimes(1)
    element.currentTime = 210
    await act(() => vi.advanceTimersByTimeAsync(1000))
    expect(savePosition).toHaveBeenLastCalledWith(12, 210, 1)
    element.currentTime = 215
    await act(async () => { fireEvent.pause(element) })
    expect(savePosition).toHaveBeenLastCalledWith(12, 215, 1)
    element.currentTime = 300
    await act(async () => { fireEvent.seeked(element) })
    expect(savePosition).toHaveBeenLastCalledWith(12, 300, 1)
    fireEvent.playing(element)
    element.currentTime = 317
    await act(async () => { cleanup() })
    expect(savePosition).toHaveBeenLastCalledWith(12, 317, 1)
    expect(recordView).toHaveBeenCalledTimes(1)
    expect(recordView).toHaveBeenCalledWith(12, 'abcdefghijklmnopqrstuv')
  })

  it('should keep playback running when a history save fails', async () => {
    vi.mocked(savePosition).mockRejectedValue(new Error('저장 실패'))
    open('/videos/12')
    const element = await player()
    await act(async () => { fireEvent.playing(element) })
    expect(savePosition).toHaveBeenCalledWith(12, 180, 1)
    expect(document.querySelector('video')).toBe(element)
    expect(screen.queryByRole('alert')).toBeNull()
    element.currentTime = 195
    await act(async () => { fireEvent.pause(element) })
    expect(savePosition).toHaveBeenLastCalledWith(12, 195, 1)
  })

  it('should send no guest history and return 401 on direct list save or delete requests when playback is anonymous', async () => {
    open('/videos/12', null)
    const element = await player()
    fireEvent.playing(element)
    fireEvent.pause(element)
    fireEvent.seeked(element)
    cleanup()
    expect(recordView).toHaveBeenCalledWith(12, 'abcdefghijklmnopqrstuv')
    expect(savePosition).not.toHaveBeenCalled()
  })
})
