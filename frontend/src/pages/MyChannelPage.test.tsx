import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchMyChannel, type ChannelResponse } from '../api/channels.ts'
import { ApiError } from '../api/client.ts'
import { fetchMe } from '../api/members.ts'
import { fetchStudioTerms } from '../api/studioTerms.ts'
import MyChannelPage from './MyChannelPage.tsx'

vi.mock('../api/channels.ts', () => ({ fetchMyChannel: vi.fn() }))
vi.mock('../api/members.ts', () => ({
  fetchMe: vi.fn(async () => ({ id: 1, email: 's@example.test', nickname: '하늘', role: 'STREAMER' })),
}))
vi.mock('../api/studioTerms.ts', () => ({
  fetchStudioTerms: vi.fn(async () => ({ agreed: false })),
  agreeStudioTerms: vi.fn(),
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
}

beforeEach(() => {
  vi.mocked(fetchMyChannel).mockReset().mockResolvedValue(CHANNEL)
})

afterEach(cleanup)

function renderPage(client = new QueryClient()) {
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={['/me']}>
        <MyChannelPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

describe('MyChannelPage', () => {
  it('should show the terms popup when a streamer who has not agreed clicks 방송하기', async () => {
    renderPage()

    fireEvent.click(await screen.findByText('방송하기'))

    expect(await screen.findByRole('dialog', { name: '약관 동의' })).not.toBeNull()
  })

  it('should go to the channel management page when a streamer who has agreed clicks 채널 관리', async () => {
    vi.mocked(fetchStudioTerms).mockResolvedValueOnce({ agreed: true })
    render(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter initialEntries={['/me']}>
          <Routes>
            <Route path="/me" element={<MyChannelPage />} />
            <Route path="/me/manage" element={<p>채널 관리 화면</p>} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )

    fireEvent.click(await screen.findByText('채널 관리'))

    expect(await screen.findByText('채널 관리 화면')).not.toBeNull()
  })

  it('should show the terms popup when a streamer who has not agreed clicks 채널 관리', async () => {
    renderPage()

    fireEvent.click(await screen.findByText('채널 관리'))

    expect(await screen.findByRole('dialog', { name: '약관 동의' })).not.toBeNull()
  })

  it('should show the follower count of my channel to a streamer', async () => {
    renderPage()

    expect(await screen.findByText('팔로워 1,234명')).not.toBeNull()
    expect(screen.getByText('·')).not.toBeNull()
  })

  it('should hide the follower count without requesting the channel when the member has no channel', async () => {
    vi.mocked(fetchMe).mockResolvedValueOnce({ id: 2, email: 'm@example.test', nickname: '구름', role: 'MEMBER' })
    renderPage()

    expect(await screen.findByRole('link', { name: '프로필 보기' })).not.toBeNull()
    expect(screen.queryByText(/팔로워/)).toBeNull()
    expect(screen.queryByText('·')).toBeNull()
    expect(fetchMyChannel).not.toHaveBeenCalled()
  })

  it('should hide the follower count while the channel is loading', async () => {
    vi.mocked(fetchMyChannel).mockReturnValue(new Promise(() => {}))
    renderPage()

    expect(await screen.findByRole('link', { name: '프로필 보기' })).not.toBeNull()
    expect(fetchMyChannel).toHaveBeenCalledTimes(1)
    expect(screen.queryByText(/팔로워/)).toBeNull()
    expect(screen.queryByText('·')).toBeNull()
  })

  it('should keep the rest of the page without the follower count when the channel request is refused', async () => {
    vi.mocked(fetchMyChannel).mockRejectedValue(new ApiError(403, null))
    const client = new QueryClient()
    renderPage(client)

    await waitFor(() => expect(client.getQueryState(['myChannel', 1])?.status).toBe('error'))
    expect(screen.queryByText(/팔로워/)).toBeNull()
    expect(screen.queryByText('·')).toBeNull()
    expect(screen.getByRole('link', { name: '프로필 보기' })).not.toBeNull()
    expect(screen.getByRole('button', { name: '채널 관리' })).not.toBeNull()
    expect(screen.getByRole('tab', { name: '동영상' })).not.toBeNull()
  })
})
