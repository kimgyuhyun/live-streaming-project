import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter, Outlet, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { deleteVideo, fetchStudioVideos, type StudioVideo } from '../api/videos.ts'
import StudioVideosPage from './StudioVideosPage.tsx'

vi.mock('../api/videos.ts', () => ({
  fetchStudioVideos: vi.fn(), deleteVideo: vi.fn(), editVideo: vi.fn(), retryVideo: vi.fn(),
}))

const video: StudioVideo = {
  id: 1, channel: { id: 2, name: '하늘', profileImage: null }, title: '저녁 방송', kind: 'REPLAY',
  durationSeconds: 65, views: 15, publishedAt: null, tags: ['노래'], imageName: null, partial: false,
  liveViewers: null, status: 'READY', isPublic: false, failureReason: null, retryable: false,
  createdAt: '2026-01-01T00:00:00Z', category: null,
}

function open(items: StudioVideo[]) {
  vi.mocked(fetchStudioVideos).mockResolvedValue({ items, hasMore: false })
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter>
        <Routes>
          <Route element={<Outlet context={{ id: 10 }} />}>
            <Route index element={<StudioVideosPage />} />
          </Route>
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.resetAllMocks()
})

describe('StudioVideosPage', () => {
  it('should show the oldest replay deletion warning and hide upload and pin controls when management opens', async () => {
    open([video])
    expect(await screen.findByText('저녁 방송')).toBeDefined()
    expect(screen.getByText('저장 공간이 부족하면 오래된 다시보기부터 삭제됩니다')).toBeDefined()
    expect(screen.queryByText(/동영상 업로드|영상 상단 고정/)).toBeNull()
    expect(screen.getByText('비공개')).toBeDefined()
    expect(screen.getByText('1:05')).toBeDefined()
  })

  it('should retain saving at 9999 ms and refresh at 10000 ms then stop polling when the last pending save completes', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    open([{ ...video, status: 'PROCESSING' }])
    await act(() => vi.advanceTimersByTimeAsync(0))
    expect(screen.getByText('저장 중')).toBeDefined()
    vi.mocked(fetchStudioVideos).mockResolvedValue({ items: [video], hasMore: false })
    await act(() => vi.advanceTimersByTimeAsync(9999))
    expect(screen.getByText('저장 중')).toBeDefined()
    expect(fetchStudioVideos).toHaveBeenCalledTimes(1)
    await act(() => vi.advanceTimersByTimeAsync(1))
    await act(() => vi.advanceTimersByTimeAsync(1))
    expect(screen.getByText('비공개')).toBeDefined()
    expect(screen.queryByText('저장 중')).toBeNull()
    await act(() => vi.advanceTimersByTimeAsync(20000))
    expect(fetchStudioVideos).toHaveBeenCalledTimes(2)
  })
})

describe('delete', () => {
  it('should retain the video when the owner dismisses confirmation', async () => {
    open([video])
    fireEvent.click(await screen.findByRole('button', { name: '삭제' }))
    const dialog = screen.getByRole('dialog')
    expect(within(dialog).getByText(/저녁 방송/)).toBeDefined()
    fireEvent.click(within(dialog).getByRole('button', { name: '취소' }))
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(screen.getByText('저녁 방송')).toBeDefined()
    expect(deleteVideo).not.toHaveBeenCalled()
  })
})

describe('retry', () => {
  it('should show the correct failure message without retry when recording was missing or the slot limit was reached', async () => {
    const failure = { ...video, status: 'FAILED' as const }
    open([
      { ...failure, failureReason: 'NO_RECORDING' },
      { ...failure, id: 2, failureReason: 'RECORDING_LIMIT' },
      { ...failure, id: 3, failureReason: 'STORE_FAILED' },
    ])
    expect(await screen.findByText('녹화된 영상이 없어 저장하지 못했습니다')).toBeDefined()
    expect(screen.getByText('동시에 녹화할 수 있는 방송 수를 넘어 저장하지 못했습니다')).toBeDefined()
    expect(screen.getByText('저장하지 못했습니다')).toBeDefined()
    expect(screen.queryByRole('button', { name: '다시 시도' })).toBeNull()
  })
})
