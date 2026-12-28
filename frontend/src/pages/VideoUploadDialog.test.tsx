import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client.ts'
import { completeUpload, putVideo, startUpload } from '../api/videoUpload.ts'
import type { VideoItem } from '../api/videos.ts'
import VideoCard from '../components/VideoCard.tsx'
import VideoUploadDialog from './VideoUploadDialog.tsx'

vi.mock('../api/videoUpload.ts', async importOriginal => ({
  ...await importOriginal<typeof import('../api/videoUpload.ts')>(),
  startUpload: vi.fn(), putVideo: vi.fn(), completeUpload: vi.fn(),
}))
vi.mock('../api/videos.ts', () => ({ deleteVideo: vi.fn() }))
vi.mock('../api/categories.ts', () => ({ fetchCategories: vi.fn(async () => []) }))

const ticket = { videoId: 42, uploadUrl: 'https://example.invalid', headers: {}, expiresAt: '2026-01-01T01:00:00Z' }
const video: VideoItem = {
  id: 42, channel: { id: 1, name: '하늘', profileImage: null }, title: '저녁', kind: 'UPLOAD',
  durationSeconds: 120, views: 0, publishedAt: '2026-01-01T00:00:00Z', tags: [], imageName: null,
  partial: false, liveViewers: 5,
}

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = function () { this.open = true }
  vi.mocked(startUpload).mockResolvedValue(ticket)
  vi.mocked(completeUpload).mockResolvedValue()
})

afterEach(() => {
  cleanup()
  vi.resetAllMocks()
  vi.unstubAllGlobals()
})

function choose(name: string) {
  const file = new File(['data'], name, { type: 'video/mp4' })
  const onComplete = vi.fn()
  const screenView = render(
    <QueryClientProvider client={new QueryClient()}>
      <VideoUploadDialog onClose={vi.fn()} onComplete={onComplete} />
    </QueryClientProvider>,
  )
  fireEvent.change(screen.getByLabelText('동영상 파일'), { target: { files: [file] } })
  return { onComplete, file, screenView }
}

function submit() {
  fireEvent.click(screen.getByRole('button', { name: '올리기' }))
}

describe('VideoUploadDialog', () => {
  it('should allow a fresh upload instead of repeating completion when the first completion fails offline and the retry returns VIDEO_NOT_FOUND after automatic cancellation', async () => {
    vi.mocked(putVideo).mockResolvedValue()
    vi.mocked(completeUpload).mockRejectedValueOnce(new TypeError('offline'))
      .mockRejectedValueOnce(new ApiError(404, { code: 'VIDEO_NOT_FOUND' }))
    vi.mocked(startUpload).mockResolvedValueOnce(ticket).mockResolvedValueOnce({ ...ticket, videoId: 43 })
    const { onComplete } = choose('영상.mp4')
    submit()
    fireEvent.click(await screen.findByRole('button', { name: '다시 시도' }))
    await waitFor(() => expect(completeUpload).toHaveBeenCalledTimes(2))
    expect((screen.getByLabelText('제목') as HTMLInputElement).disabled).toBe(false)
    submit()
    await waitFor(() => expect(onComplete).toHaveBeenCalledWith(43))
    expect(vi.mocked(completeUpload).mock.calls).toEqual([[42], [42], [43]])
    expect(putVideo).toHaveBeenCalledTimes(2)
  })
  it('should retry completion for the original video without another start or PUT when the first completion commits but its response is lost and the user retries', async () => {
    vi.mocked(putVideo).mockResolvedValue()
    vi.mocked(completeUpload).mockRejectedValueOnce(new TypeError('response lost'))
    const request = vi.fn(async () => new Response(null, { status: 204 }))
    vi.stubGlobal('fetch', request)
    const { onComplete } = choose('영상.mp4')
    submit()
    await screen.findByRole('alert')
    expect(onComplete).not.toHaveBeenCalled()
    fireEvent.click(screen.getByRole('button', { name: /올리기|다시 시도/ }))
    await waitFor(() => expect(onComplete).toHaveBeenCalledWith(42))
    expect(startUpload).toHaveBeenCalledTimes(1)
    expect(putVideo).toHaveBeenCalledTimes(1)
    expect(vi.mocked(completeUpload).mock.calls).toEqual([[42], [42]])
    expect(request).not.toHaveBeenCalled()
  })
  it('should abort the transfer and send one keepalive DELETE when the user closes the dialog or pagehide fires', async () => {
    const actual = await vi.importActual<typeof import('../api/videoUpload.ts')>('../api/videoUpload.ts')
    vi.mocked(putVideo).mockImplementation(actual.putVideo)
    const send = vi.fn()
    const abort = vi.fn()
    const request = vi.fn(async () => new Response(null, { status: 204 }))
    vi.stubGlobal('fetch', request)
    vi.stubGlobal('XMLHttpRequest', class {
      upload = {}
      open = vi.fn()
      send = send
      onabort?: () => void
      abort() {
        abort()
        this.onabort?.()
      }
    })
    for (const action of ['취소', 'pagehide']) {
      const { screenView } = choose('영상.mp4')
      submit()
      await waitFor(() => expect(send).toHaveBeenCalledTimes(1))
      if (action === '취소') fireEvent.click(screen.getByRole('button', { name: action }))
      else fireEvent(window, new Event(action))
      screenView.unmount()
      expect(abort).toHaveBeenCalledTimes(1)
      expect(request).toHaveBeenCalledTimes(1)
      expect(request).toHaveBeenCalledWith('/api/studio/videos/42',
        expect.objectContaining({ method: 'DELETE', keepalive: true }))
      expect(completeUpload).not.toHaveBeenCalled()
      vi.clearAllMocks()
    }
  })
  it('should show progress and publish a playable channel video without replay badges only after verification when a titled two minute H264 AAC MP4 is uploaded', async () => {
    const { onComplete, file, screenView } = choose('영상.mp4')
    let resolve!: () => void
    const sent = new Promise<void>(done => { resolve = done })
    vi.mocked(putVideo).mockImplementation((_ticket, _file, progress) => {
      progress(50)
      return sent
    })
    fireEvent.change(screen.getByLabelText('제목'), { target: { value: '저녁' } })
    submit()
    expect(await screen.findByText('50%')).toBeDefined()
    expect(startUpload).toHaveBeenCalledWith({ title: '저녁', sizeBytes: 4 })
    expect(putVideo).toHaveBeenCalledWith(ticket, file, expect.any(Function))
    expect(completeUpload).not.toHaveBeenCalled()
    expect(onComplete).not.toHaveBeenCalled()
    await act(() => resolve())
    expect(completeUpload).toHaveBeenCalledWith(42)
    expect(onComplete).toHaveBeenCalledWith(42)
    screenView.unmount()
    render(<VideoCard video={video} />)
    expect(screen.getByText('저녁')).toBeDefined()
    expect(screen.getByText('2:00')).toBeDefined()
    expect(screen.queryByText(/다시보기|시청된 라이브/)).toBeNull()
  })
  it('should cancel the previous upload and start a new one when 이전 것을 취소하고 올리기 is chosen with enough room', async () => {
    vi.mocked(startUpload).mockRejectedValueOnce(new ApiError(409, { code: 'VIDEO_UPLOAD_IN_PROGRESS' }))
    const { onComplete } = choose('영상.mp4')
    submit()
    const replace = await screen.findByRole('button', { name: '이전 것을 취소하고 올리기' })
    expect(putVideo).not.toHaveBeenCalled()
    fireEvent.click(replace)
    await waitFor(() => expect(onComplete).toHaveBeenCalledWith(42))
    expect(startUpload).toHaveBeenLastCalledWith({ title: '영상', sizeBytes: 4, replacePrevious: true })
    expect(putVideo).toHaveBeenCalledTimes(1)
  })
  it('should accept 1 and 50 character titles and default the title to the first 50 filename characters without extension when optional category and tags are omitted', async () => {
    choose('가'.repeat(51) + '.mp4')
    expect((screen.getByLabelText('제목') as HTMLInputElement).value).toBe('가'.repeat(50))
    submit()
    await waitFor(() => expect(startUpload).toHaveBeenCalledWith({ title: '가'.repeat(50), sizeBytes: 4 }))
  })
})
