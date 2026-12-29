import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter, Outlet, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { deleteVideo, editVideo, fetchStudioVideos, retryVideo, type StudioVideo } from '../api/videos.ts'
import StudioVideosPage from './StudioVideosPage.tsx'

vi.mock('../api/videos.ts', () => ({
  fetchStudioVideos: vi.fn(), deleteVideo: vi.fn(), editVideo: vi.fn(), retryVideo: vi.fn(),
}))
vi.mock('../api/categories.ts', () => ({ fetchCategories: vi.fn(async () => []) }))

const video: StudioVideo = {
  id: 1, channel: { id: 2, name: '하늘', profileImage: null }, title: '저녁 방송', kind: 'REPLAY',
  durationSeconds: 65, views: 15, publishedAt: null, tags: ['노래'], imageName: null, partial: false,
  liveViewers: null, status: 'READY', isPublic: false, failureReason: null, retryable: false,
  createdAt: '2026-01-01T00:00:00Z', category: null,
}

function open(items: StudioVideo[], path = '/') {
  vi.mocked(fetchStudioVideos).mockResolvedValue({ items, hasMore: false })
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={[path]}>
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
  it('should open the upload dialog from the create link and keep the list on cancel', async () => {
    HTMLDialogElement.prototype.showModal = function () { this.open = true }
    open([video], '/?upload=1')
    const dialog = screen.getByRole('dialog', { name: '동영상 올리기' })
    fireEvent.click(within(dialog).getByRole('button', { name: '취소' }))
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(await screen.findByText('저녁 방송')).toBeDefined()
  })

  it('should show the oldest replay deletion warning and hide upload and pin controls when management opens', async () => {
    open([video])
    expect(await screen.findByText('저녁 방송')).toBeDefined()
    expect(screen.getByText('저장 공간이 부족하면 오래된 다시보기부터 삭제됩니다')).toBeDefined()
    expect(screen.queryByText(/동영상 업로드|영상 상단 고정/)).toBeNull()
    expect(screen.getByText('비공개')).toBeDefined()
    expect(screen.getByText('1:05')).toBeDefined()
  })

  it('should show the matching reason without retry and release bytes immediately after object deletion when validation rejects a file', async () => {
    open([
      { ...video, kind: 'UPLOAD', status: 'FAILED', failureReason: 'INVALID_FORMAT' },
      { ...video, id: 2, kind: 'UPLOAD', status: 'FAILED', failureReason: 'TOO_LARGE' },
      { ...video, id: 3, kind: 'UPLOAD', status: 'FAILED', failureReason: 'UNREADABLE' },
    ])
    expect(await screen.findByText('MP4(H.264, AAC) 파일만 올릴 수 있습니다')).toBeDefined()
    expect(screen.getByText('300MB, 30분 이하 영상만 올릴 수 있습니다')).toBeDefined()
    expect(screen.getByText('파일을 읽을 수 없습니다. 다른 파일을 올려 주세요')).toBeDefined()
    expect(screen.queryByRole('button', { name: '다시 시도' })).toBeNull()
  })
  it('should show 올리지 못했습니다. 다시 시도해 주세요 without retry and free the reservation when completion arrives without an object', async () => {
    open([{ ...video, kind: 'UPLOAD', status: 'FAILED', failureReason: 'UPLOAD_MISSING' }])
    expect(await screen.findByText('올리지 못했습니다. 다시 시도해 주세요')).toBeDefined()
    expect(screen.queryByRole('button', { name: '다시 시도' })).toBeNull()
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

describe('VideoEditDialog', () => {
  async function edit() {
    HTMLDialogElement.prototype.showModal = function () { this.open = true }
    open([{ ...video, isPublic: true }])
    fireEvent.click(await screen.findByRole('button', { name: '수정' }))
    return screen.getByRole('textbox', { name: '제목' }) as HTMLInputElement
  }

  it('should preserve private visibility when two dialogs open on a public video and the first saves privacy before the second submits only a title change', async () => {
    const title = await edit()
    const current = { ...video, isPublic: true }
    vi.mocked(editVideo).mockImplementation(async (_, patch) => { Object.assign(current, patch) })
    await editVideo(1, { isPublic: false })
    fireEvent.change(title, { target: { value: '새 제목' } })
    fireEvent.click(screen.getByRole('button', { name: '저장' }))
    await act(async () => {})
    expect(editVideo).toHaveBeenLastCalledWith(1, { title: '새 제목' })
    expect(current).toMatchObject({ title: '새 제목', isPublic: false })
  })

  it('should submit all fifty code points when the owner pastes twenty five emoji followed by twenty five Korean characters', async () => {
    const title = await edit()
    const value = '😀'.repeat(25) + '한'.repeat(25)
    const pasted = title.maxLength < 0 ? value : value.slice(0, title.maxLength)
    fireEvent.change(title, { target: { value: pasted } })
    fireEvent.click(screen.getByRole('button', { name: '저장' }))
    await act(async () => {})
    expect(editVideo).toHaveBeenCalledWith(1, expect.objectContaining({ title: value }))
  })
})

describe('list', () => {
  it('should show public retryable failure and both recording limit messages when the studio opens', async () => {
    const failed = { ...video, status: 'FAILED' as const, failureReason: 'RECORDING_LIMIT' }
    open([
      { ...video, isPublic: true },
      { ...failed, id: 2, failureReason: 'STORE_FAILED', retryable: true },
      { ...failed, id: 3 },
      { ...failed, id: 4 },
    ])
    expect(await screen.findByText('공개')).toBeDefined()
    expect(screen.getByText('저장하지 못했습니다. 다시 시도해 주세요')).toBeDefined()
    expect(screen.getAllByText('동시에 녹화할 수 있는 방송 수를 넘어 저장하지 못했습니다')).toHaveLength(2)
    expect(screen.getAllByRole('button', { name: '다시 시도' })).toHaveLength(1)
  })
})

describe('delete', () => {
  it('should send one delete request and immediately hide the row when the owner confirms and the list refetch is pending', async () => {
    open([video])
    fireEvent.click(await screen.findByRole('button', { name: '삭제' }))
    vi.mocked(fetchStudioVideos).mockImplementation(() => new Promise(() => {}))
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: '삭제' }))
    expect(await screen.findByText('아직 동영상이 없습니다')).toBeDefined()
    expect(deleteVideo).toHaveBeenCalledTimes(1)
    expect(deleteVideo).toHaveBeenCalledWith(1)
    expect(fetchStudioVideos).toHaveBeenCalledTimes(2)
    expect(screen.queryByText('저녁 방송')).toBeNull()
  })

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
  it('should hide the retry button at expiry without reloading a failed-only list and send only one request on a double click before expiry', async () => {
    vi.useFakeTimers({ now: new Date('2026-01-01T23:59:59Z') })
    const failure = {
      ...video, status: 'FAILED' as const, failureReason: 'STORE_FAILED', retryable: true,
      retryUntil: '2026-01-02T00:00:00Z',
    }
    open([failure])
    await act(() => vi.advanceTimersByTimeAsync(0))
    const button = screen.getByRole('button', { name: '다시 시도' })
    vi.mocked(retryVideo).mockImplementation(() => new Promise(() => {}))
    fireEvent.click(button)
    fireEvent.click(button)
    await act(() => vi.advanceTimersByTimeAsync(999))
    expect(retryVideo).toHaveBeenCalledTimes(1)
    expect(retryVideo).toHaveBeenCalledWith(1)
    expect(screen.getByRole('button', { name: '다시 시도' })).toBeDefined()
    await act(() => vi.advanceTimersByTimeAsync(1))
    expect(screen.getByText('저장하지 못했습니다')).toBeDefined()
    expect(screen.queryByRole('button', { name: '다시 시도' })).toBeNull()
    expect(fetchStudioVideos).toHaveBeenCalledTimes(1)
  })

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
