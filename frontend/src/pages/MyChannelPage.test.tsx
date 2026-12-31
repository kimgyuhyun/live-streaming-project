import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchMyChannel, type ChannelResponse } from '../api/channels.ts'
import { ApiError } from '../api/client.ts'
import { createQueryClient } from '../api/queryClient.ts'
import { fetchMe } from '../api/members.ts'
import { fetchStudioTerms } from '../api/studioTerms.ts'
import MyChannelPage from './MyChannelPage.tsx'

vi.mock('../api/channels.ts', () => ({ fetchMyChannel: vi.fn() }))
vi.mock('../api/members.ts', () => ({
  fetchMe: vi.fn(async () => ({ id: 1, email: 's@example.test', nickname: '하늘', role: 'STREAMER', profileImage: null })),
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
  images: { profile: null, preview: null, banner: null },
}

beforeEach(() => {
  // 한 번만 쓰는 응답이 남아 다음 테스트로 넘어가지 않게 처음 모양으로 되돌린다
  vi.mocked(fetchMe).mockReset()
  vi.mocked(fetchStudioTerms).mockReset()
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

// 이미 받은 값이 있는 채로 다시 조회하고, 그 결과가 화면에 그려질 때까지 기다린다
async function refetch(client: QueryClient, queryKey: readonly unknown[]) {
  await act(async () => {
    await client.invalidateQueries({ queryKey, exact: true })
    await new Promise((resolve) => setTimeout(resolve, 0))
  })
}

function photo(name: string) {
  return document.querySelector(`img[src="/images/${name}.jpg"]`)
}

function bannerButton() {
  return screen.queryByRole('button', { name: '배너 설정하기' })
}

const STREAMER = { id: 1, email: 's@example.test', nickname: '하늘', role: 'STREAMER', profileImage: null } as const

describe('MyChannelPage', () => {
  it('should show my profile image, and the banner only on the 홈 tab', async () => {
    vi.mocked(fetchMe).mockResolvedValueOnce({ ...STREAMER, profileImage: 'face' })
    vi.mocked(fetchMyChannel).mockResolvedValue({ ...CHANNEL, images: { profile: 'face', preview: null, banner: 'wide' } })
    renderPage()

    await waitFor(() => expect(photo('wide')).not.toBeNull())
    expect(photo('face')).not.toBeNull()
    expect(bannerButton()).toBeNull()

    fireEvent.click(screen.getByRole('tab', { name: '동영상' }))
    expect(photo('wide')).toBeNull()
    expect(photo('face')).not.toBeNull()
  })

  it('should lead to the channel management page from 배너 설정하기 when a streamer or an operator has no banner', async () => {
    for (const role of ['STREAMER', 'OPERATOR'] as const) {
      vi.mocked(fetchMe).mockResolvedValueOnce({ ...STREAMER, role })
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

      fireEvent.click(await screen.findByRole('button', { name: '배너 설정하기' }))

      expect(await screen.findByText('채널 관리 화면')).not.toBeNull()
      cleanup()
    }
  })

  it('should show 배너 설정하기 and ask for the terms first when the streamer has not agreed', async () => {
    vi.mocked(fetchMyChannel).mockRejectedValue(
      new ApiError(403, { code: 'STUDIO_TERMS_NOT_AGREED', message: '스튜디오 약관에 동의해야 합니다' }),
    )
    renderPage()

    fireEvent.click(await screen.findByRole('button', { name: '배너 설정하기' }))

    expect(await screen.findByRole('dialog', { name: '약관 동의' })).not.toBeNull()
  })

  it('should hide 배너 설정하기 from a member without a channel', async () => {
    vi.mocked(fetchMe).mockResolvedValueOnce({ ...STREAMER, role: 'MEMBER' })
    renderPage()

    expect(await screen.findByRole('tab', { name: '홈', selected: true })).not.toBeNull()
    expect(bannerButton()).toBeNull()
  })

  it('should hide 배너 설정하기 while the channel is loading and when it cannot be read', async () => {
    vi.mocked(fetchMyChannel).mockReturnValue(new Promise(() => {}))
    renderPage()
    expect(await screen.findByRole('button', { name: '채널 관리' })).not.toBeNull()
    expect(fetchMyChannel).toHaveBeenCalledTimes(1)
    expect(bannerButton()).toBeNull()
    cleanup()

    vi.mocked(fetchMyChannel).mockRejectedValue(new ApiError(503, { code: 'SERVICE_UNAVAILABLE', message: '잠시 후' }))
    const client = new QueryClient()
    renderPage(client)
    await waitFor(() => expect(client.getQueryState(['myChannel', 1])?.status).toBe('error'))
    expect(screen.getByRole('button', { name: '채널 관리' })).not.toBeNull()
    expect(bannerButton()).toBeNull()
  })

  it('should show neither the banner nor 배너 설정하기 when the banner fails to load', async () => {
    vi.mocked(fetchMyChannel).mockResolvedValue({ ...CHANNEL, images: { profile: null, preview: null, banner: 'wide' } })
    renderPage()

    fireEvent.error(await screen.findByRole('img', { name: '채널 배너' }))

    expect(photo('wide')).toBeNull()
    expect(bannerButton()).toBeNull()
  })

  it('should show the terms popup and open the live studio after agreeing from 방송하기', async () => {
    render(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter initialEntries={['/me']}>
          <Routes>
            <Route path="/me" element={<MyChannelPage />} />
            <Route path="/studio/broadcast/live" element={<p>방송하기 화면</p>} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )

    fireEvent.click(await screen.findByText('방송하기'))

    expect(await screen.findByRole('dialog', { name: '약관 동의' })).not.toBeNull()
    fireEvent.click(screen.getByRole('checkbox', { name: '모두 동의하기' }))
    fireEvent.click(screen.getByRole('button', { name: '스튜디오 가입' }))
    expect(await screen.findByText('방송하기 화면')).toBeTruthy()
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
    vi.mocked(fetchMe).mockResolvedValueOnce({ id: 2, email: 'm@example.test', nickname: '구름', role: 'MEMBER', profileImage: null })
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

  it('should keep the chosen tab of my channel when a member refetch fails', async () => {
    vi.mocked(fetchMe).mockResolvedValue(STREAMER)
    const client = new QueryClient()
    renderPage(client)
    fireEvent.click(await screen.findByRole('tab', { name: '정보' }))
    vi.mocked(fetchMe).mockRejectedValue(new TypeError('Failed to fetch'))

    await refetch(client, ['me'])

    expect(screen.queryByRole('tab', { name: '정보' })?.getAttribute('aria-selected')).toBe('true')
  })

  it('should ask to log in when a member refetch answers 401', async () => {
    vi.mocked(fetchMe).mockResolvedValue(STREAMER)
    const client = createQueryClient()
    renderPage(client)
    await screen.findByRole('heading', { name: '하늘' })
    vi.mocked(fetchMe).mockRejectedValue(new ApiError(401, null))

    await refetch(client, ['me'])

    expect(screen.queryByRole('link', { name: '로그인' })).not.toBeNull()
    expect(screen.queryByRole('heading', { name: '하늘' })).toBeNull()
  })
})
