import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import type { ReactNode } from 'react'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { fetchMyChannel, uploadChannelImage, type ChannelResponse } from '../api/channels.ts'
import MyChannelPage from '../pages/MyChannelPage.tsx'
import SearchPage from '../pages/SearchPage.tsx'
import ChannelImagePicker from './ChannelImagePicker.tsx'

vi.mock('../api/channels.ts', () => ({
  fetchMyChannel: vi.fn(),
  uploadChannelImage: vi.fn(),
  deleteChannelImage: vi.fn(),
}))
vi.mock('../api/members.ts', () => ({
  fetchMe: vi.fn(async () => ({ id: 1, email: 's@example.test', nickname: '하늘', role: 'STREAMER', profileImage: null })),
}))
vi.mock('../api/studioTerms.ts', () => ({
  fetchStudioTerms: vi.fn(async () => ({ agreed: true })),
  agreeStudioTerms: vi.fn(),
}))
vi.mock('./prepareChannelImage.ts', async (original) => ({
  ...(await original<typeof import('./prepareChannelImage.ts')>()),
  prepareChannelImage: vi.fn(async () => new Blob(['cropped'], { type: 'image/jpeg' })),
}))

const CHANNEL: ChannelResponse = {
  id: 7,
  name: '하늘',
  description: '',
  live: false,
  title: '하늘의 방송',
  demo: false,
  followerCount: 1234,
  viewerCount: 0,
  category: null,
  tags: [],
  links: [],
  images: { profile: null, preview: null, banner: null },
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe('ChannelImagePicker', () => {
  it('should read my channel again and show the saved banner when the upload response arrives while the first lookup of my channel is held open', async () => {
    URL.createObjectURL = vi.fn(() => 'blob:cropped')
    URL.revokeObjectURL = vi.fn()
    const saved = { ...CHANNEL, images: { profile: null, preview: null, banner: 'new-banner' } }
    let finishUpload!: (channel: ChannelResponse) => void
    vi.mocked(uploadChannelImage).mockReturnValue(new Promise((resolve) => { finishUpload = resolve }))
    // 첫 조회는 끝나지 않는다. 그다음부터는 저장한 값을 준다
    vi.mocked(fetchMyChannel).mockReturnValueOnce(new Promise(() => {})).mockResolvedValue(saved)
    const client = new QueryClient()
    const screenOf = (page: ReactNode) => (
      <QueryClientProvider client={client}>
        <MemoryRouter>{page}</MemoryRouter>
      </QueryClientProvider>
    )
    const { container, rerender } = render(
      screenOf(<ChannelImagePicker kind="banner" channel={CHANNEL} notes={[]} />),
    )
    fireEvent.change(container.querySelector('input[type="file"]') as HTMLInputElement, {
      target: { files: [new File(['x'], 'a.jpg', { type: 'image/jpeg' })] },
    })
    fireEvent.click(await screen.findByRole('button', { name: '저장' }))
    await waitFor(() => expect(uploadChannelImage).toHaveBeenCalledTimes(1))
    rerender(screenOf(<MyChannelPage />))
    await waitFor(() => expect(fetchMyChannel).toHaveBeenCalledTimes(1))

    await act(async () => finishUpload(saved))

    await waitFor(() => expect(container.querySelector('img[src="/images/new-banner.jpg"]')).not.toBeNull())
    expect(screen.getByText('팔로워 1,234명')).not.toBeNull()
  })

  it('should show the default picture when the saved preview cannot be loaded', () => {
    const { container } = render(
      <QueryClientProvider client={new QueryClient()}>
        <ChannelImagePicker
          kind="preview"
          channel={{ ...CHANNEL, images: { profile: null, preview: 'gone', banner: null } }}
          notes={[]}
        />
      </QueryClientProvider>,
    )
    const image = container.querySelector('img[src="/images/gone.jpg"]') as HTMLImageElement
    expect(image).not.toBeNull()

    fireEvent.error(image)

    expect(container.querySelector('img')).toBeNull()
    expect(screen.getByRole('img', { name: '기본 미리보기 이미지' })).not.toBeNull()
  })

  it('should search broadcasts again when the search results are reopened after a preview is saved', async () => {
    URL.createObjectURL = vi.fn(() => 'blob:cropped')
    URL.revokeObjectURL = vi.fn()
    let previewImage = 'old-preview'
    const searches: string[] = []
    vi.stubGlobal('fetch', vi.fn(async (url: string) => {
      if (!url.startsWith('/api/search/broadcasts?')) return Response.json({ items: [], hasMore: false })
      searches.push(url)
      return Response.json({
        snapshot: 1,
        items: [{
          broadcastId: 1, channelId: 7, channelName: '하늘', title: '하늘의 방송', viewerCount: 1,
          startedAt: '2026-12-25T00:00:00', category: null, tags: [], profileImage: null, previewImage,
        }],
        hasMore: false,
        nextCursor: null,
      })
    }))
    vi.mocked(uploadChannelImage).mockImplementation(async () => {
      previewImage = 'new-preview'
      return { ...CHANNEL, images: { profile: null, preview: 'new-preview', banner: null } }
    })
    const client = new QueryClient()
    const screenOf = (page: ReactNode) => (
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={['/search?q=sky']}>{page}</MemoryRouter>
      </QueryClientProvider>
    )
    const { container, rerender } = render(screenOf(<SearchPage />))
    await waitFor(() => expect(container.querySelector('img[src="/images/old-preview.jpg"]')).not.toBeNull())
    rerender(screenOf(<ChannelImagePicker kind="preview" channel={CHANNEL} notes={[]} />))
    fireEvent.change(container.querySelector('input[type="file"]') as HTMLInputElement, {
      target: { files: [new File(['x'], 'a.jpg', { type: 'image/jpeg' })] },
    })
    fireEvent.click(await screen.findByRole('button', { name: '저장' }))
    await waitFor(() => expect(screen.queryByRole('button', { name: '저장' })).toBeNull())
    expect(searches).toHaveLength(1)

    rerender(screenOf(<SearchPage />))

    await waitFor(() => expect(container.querySelector('img[src="/images/new-preview.jpg"]')).not.toBeNull())
    expect(searches).toHaveLength(2)
  })

  it('should show the new preview in the reopened search results when a search held open before saving answers with the old preview after the save response', async () => {
    URL.createObjectURL = vi.fn(() => 'blob:cropped')
    URL.revokeObjectURL = vi.fn()
    const order: string[] = []
    const found = (previewImage: string) => Response.json({
      snapshot: 1,
      items: [{
        broadcastId: 1, channelId: 7, channelName: '하늘', title: '하늘의 방송', viewerCount: 1,
        startedAt: '2026-12-25T00:00:00', category: null, tags: [], profileImage: null, previewImage,
      }],
      hasMore: false,
      nextCursor: null,
    })
    let answerOldSearch!: (response: Response) => void
    vi.stubGlobal('fetch', vi.fn(async (url: string) => {
      if (!url.startsWith('/api/search/broadcasts?')) return Response.json({ items: [], hasMore: false })
      order.push('search sent')
      // 첫 검색은 저장 전 값을 읽고 답이 늦는다. 그다음부터는 저장한 값을 준다
      if (order.length === 1) return new Promise<Response>((resolve) => { answerOldSearch = resolve })
      return found('new-preview')
    }))
    let finishUpload!: (channel: ChannelResponse) => void
    vi.mocked(uploadChannelImage).mockReset().mockReturnValue(new Promise((resolve) => { finishUpload = resolve }))
    const client = new QueryClient()
    const screenOf = (page: ReactNode) => (
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={['/search?q=sky']}>{page}</MemoryRouter>
      </QueryClientProvider>
    )
    const { container, rerender } = render(
      screenOf(<ChannelImagePicker kind="preview" channel={CHANNEL} notes={[]} />),
    )
    fireEvent.change(container.querySelector('input[type="file"]') as HTMLInputElement, {
      target: { files: [new File(['x'], 'a.jpg', { type: 'image/jpeg' })] },
    })
    fireEvent.click(await screen.findByRole('button', { name: '저장' }))
    await waitFor(() => expect(uploadChannelImage).toHaveBeenCalledTimes(1))
    rerender(screenOf(<SearchPage />))
    await waitFor(() => expect(order).toEqual(['search sent']))

    await act(async () => {
      order.push('saved')
      finishUpload({ ...CHANNEL, images: { profile: null, preview: 'new-preview', banner: null } })
      await new Promise((resolve) => setTimeout(resolve, 20))
    })
    await act(async () => {
      order.push('old answer')
      answerOldSearch(found('old-preview'))
      await new Promise((resolve) => setTimeout(resolve, 20))
    })
    expect(order.filter((step) => step !== 'search sent')).toEqual(['saved', 'old answer'])
    rerender(screenOf(<p>다른 화면</p>))
    rerender(screenOf(<SearchPage />))

    await waitFor(() => expect(container.querySelector('img[src="/images/new-preview.jpg"]')).not.toBeNull())
    expect(container.querySelector('img[src="/images/old-preview.jpg"]')).toBeNull()
  })

  it('should show the new profile when the channel search results are reopened after a profile is saved', async () => {
    URL.createObjectURL = vi.fn(() => 'blob:cropped')
    URL.revokeObjectURL = vi.fn()
    let profileImage = 'old-profile'
    const searches: string[] = []
    vi.stubGlobal('fetch', vi.fn(async (url: string) => {
      if (!url.startsWith('/api/search/channels?')) {
        return Response.json({ snapshot: null, items: [], hasMore: false, nextCursor: null })
      }
      searches.push(url)
      return Response.json({
        items: [{ channelId: 7, name: '하늘', followerCount: 1234, live: false, profileImage }],
        hasMore: false,
      })
    }))
    vi.mocked(uploadChannelImage).mockReset().mockImplementation(async () => {
      profileImage = 'new-profile'
      return { ...CHANNEL, images: { profile: 'new-profile', preview: null, banner: null } }
    })
    const client = new QueryClient()
    const screenOf = (page: ReactNode) => (
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={['/search?q=sky']}>{page}</MemoryRouter>
      </QueryClientProvider>
    )
    const { container, rerender } = render(screenOf(<SearchPage />))
    await waitFor(() => expect(container.querySelector('img[src="/images/old-profile.jpg"]')).not.toBeNull())
    rerender(screenOf(<ChannelImagePicker kind="profile" channel={CHANNEL} notes={[]} />))
    fireEvent.change(container.querySelector('input[type="file"]') as HTMLInputElement, {
      target: { files: [new File(['x'], 'a.jpg', { type: 'image/jpeg' })] },
    })
    fireEvent.click(await screen.findByRole('button', { name: '저장' }))
    await waitFor(() => expect(screen.queryByRole('button', { name: '저장' })).toBeNull())
    expect(searches).toHaveLength(1)

    rerender(screenOf(<SearchPage />))

    await waitFor(() => expect(container.querySelector('img[src="/images/new-profile.jpg"]')).not.toBeNull())
    expect(searches).toHaveLength(2)
  })

  it('should show the new profile in the channel search results when a search held open before saving answers with the old profile after the save response', async () => {
    URL.createObjectURL = vi.fn(() => 'blob:cropped')
    URL.revokeObjectURL = vi.fn()
    const order: string[] = []
    const found = (profileImage: string) => Response.json({
      items: [{ channelId: 7, name: '하늘', followerCount: 1234, live: false, profileImage }],
      hasMore: false,
    })
    let answerOldSearch!: (response: Response) => void
    vi.stubGlobal('fetch', vi.fn(async (url: string) => {
      if (!url.startsWith('/api/search/channels?')) {
        return Response.json({ snapshot: null, items: [], hasMore: false, nextCursor: null })
      }
      order.push('search sent')
      // 첫 검색은 저장 전 값을 읽고 답이 늦는다. 그다음부터는 저장한 값을 준다
      if (order.length === 1) return new Promise<Response>((resolve) => { answerOldSearch = resolve })
      return found('new-profile')
    }))
    let finishUpload!: (channel: ChannelResponse) => void
    vi.mocked(uploadChannelImage).mockReset().mockReturnValue(new Promise((resolve) => { finishUpload = resolve }))
    const client = new QueryClient()
    const screenOf = (page: ReactNode) => (
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={['/search?q=sky']}>{page}</MemoryRouter>
      </QueryClientProvider>
    )
    const { container, rerender } = render(
      screenOf(<ChannelImagePicker kind="profile" channel={CHANNEL} notes={[]} />),
    )
    fireEvent.change(container.querySelector('input[type="file"]') as HTMLInputElement, {
      target: { files: [new File(['x'], 'a.jpg', { type: 'image/jpeg' })] },
    })
    fireEvent.click(await screen.findByRole('button', { name: '저장' }))
    await waitFor(() => expect(uploadChannelImage).toHaveBeenCalledTimes(1))
    rerender(screenOf(<SearchPage />))
    await waitFor(() => expect(order).toEqual(['search sent']))

    await act(async () => {
      order.push('saved')
      finishUpload({ ...CHANNEL, images: { profile: 'new-profile', preview: null, banner: null } })
      await new Promise((resolve) => setTimeout(resolve, 20))
    })
    await act(async () => {
      order.push('old answer')
      answerOldSearch(found('old-profile'))
      await new Promise((resolve) => setTimeout(resolve, 20))
    })

    expect(order.filter((step) => step !== 'search sent')).toEqual(['saved', 'old answer'])
    await waitFor(() => expect(container.querySelector('img[src="/images/new-profile.jpg"]')).not.toBeNull())
    expect(container.querySelector('img[src="/images/old-profile.jpg"]')).toBeNull()
  })
})
