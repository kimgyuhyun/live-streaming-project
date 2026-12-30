import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client.ts'
import { fetchFollowing, type FollowingChannel } from '../api/follows.ts'
import { fetchFollowingVideos } from '../api/videos.ts'
import FollowingPage from './FollowingPage.tsx'

vi.mock('../api/follows.ts', () => ({ fetchFollowing: vi.fn() }))
vi.mock('../api/community.ts', () => ({ fetchFollowingPosts: async () => ({ items: [] }) }))

vi.mock('../api/videos.ts', () => ({ fetchFollowingVideos: vi.fn() }))

const fetchFollowingMock = vi.mocked(fetchFollowing)

function channel(channelId: number, name: string, live = false, title = `${name}의 방송`): FollowingChannel {
  return { channelId, name, live, title, profileImage: null, previewImage: null }
}

function renderPage() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  client.setQueryData(['me'], { id: 1 })
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={['/following']}>
        <Routes>
          <Route path="/following" element={<FollowingPage />} />
          <Route path="/channels/:channelId" element={<p>채널 화면</p>} />
          <Route path="/login" element={<p>로그인 화면</p>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

// 이름이 붙은 칸(라이브·최근 동영상·최근 소식·오프라인·채널)
function section(name: string): HTMLElement {
  return screen.getByRole('region', { name })
}

function linksIn(name: string): (string | null)[] {
  return within(section(name))
    .getAllByRole('link')
    .map((link) => link.getAttribute('href'))
}

// 이름이 든 목록 칸
function itemOf(name: string): HTMLElement {
  return screen.getByText(name).closest('li') as HTMLElement
}

beforeEach(() => {
  fetchFollowingMock.mockReset()
  vi.mocked(fetchFollowingVideos).mockResolvedValue({ items: [], hasMore: false })
})

afterEach(cleanup)

describe('FollowingPage', () => {
  it('should show the profile image on the live card and in the channel row', async () => {
    fetchFollowingMock.mockResolvedValue({
      items: [
        { ...channel(12, '연필깎이', true), profileImage: 'pencil' },
        { ...channel(11, '스쿼트왕'), profileImage: 'squat' },
      ],
      hasMore: false,
    })
    renderPage()
    await screen.findByText('연필깎이')

    expect(itemOf('연필깎이').querySelector('img[src="/images/pencil.jpg"]')).not.toBeNull()
    expect(itemOf('스쿼트왕').querySelector('img')?.getAttribute('src')).toBe('/images/squat.jpg')
  })

  it('should pass the preview image to the card of a live channel', async () => {
    fetchFollowingMock.mockResolvedValue({
      items: [{ ...channel(12, '연필깎이', true), profileImage: 'pencil', previewImage: 'desk' }],
      hasMore: false,
    })
    renderPage()
    await screen.findByText('연필깎이')

    expect(itemOf('연필깎이').querySelector('img[src="/images/desk.jpg"]')).not.toBeNull()
  })

  it('should list live channels under 라이브 and the rest under 오프라인 in the order the server returns', async () => {
    fetchFollowingMock.mockResolvedValue({
      items: [channel(12, '연필깎이', true), channel(14, '도레미', true), channel(11, '스쿼트왕'), channel(13, '공부하는곰')],
      hasMore: false,
    })
    renderPage()
    await screen.findByText('연필깎이')

    expect([linksIn('라이브'), linksIn('오프라인')]).toEqual([
      ['/channels/12', '/channels/14'],
      ['/channels/11', '/channels/13'],
    ])
  })

  it('should show 라이브, 최근 동영상, 최근 소식, 오프라인 in this order on the 전체 tab', async () => {
    fetchFollowingMock.mockResolvedValue({ items: [channel(12, '연필깎이', true), channel(11, '스쿼트왕')], hasMore: false })
    renderPage()
    await screen.findByText('연필깎이')

    expect(screen.getAllByRole('region').map((region) => region.getAttribute('aria-label'))).toEqual([
      '라이브',
      '최근 동영상',
      '최근 소식',
      '오프라인',
    ])
  })

  it('should show the number of live channels next to 라이브', async () => {
    fetchFollowingMock.mockResolvedValue({
      items: [channel(12, '연필깎이', true), channel(14, '도레미', true), channel(11, '스쿼트왕')],
      hasMore: false,
    })
    renderPage()
    await screen.findByText('연필깎이')

    expect(within(section('라이브')).getByRole('heading', { level: 2 }).textContent).toBe('라이브 2')
  })

  it('should not show 라이브 on the 전체 tab when no followed channel is live', async () => {
    fetchFollowingMock.mockResolvedValue({ items: [channel(11, '스쿼트왕')], hasMore: false })
    renderPage()
    await screen.findByText('스쿼트왕')

    expect(screen.queryByRole('region', { name: '라이브' })).toBeNull()
  })

  it('should show only the 라이브 section when the 라이브 tab is clicked', async () => {
    fetchFollowingMock.mockResolvedValue({ items: [channel(12, '연필깎이', true), channel(11, '스쿼트왕')], hasMore: false })
    renderPage()
    await screen.findByText('연필깎이')

    fireEvent.click(screen.getByRole('button', { name: '라이브' }))

    expect(screen.getAllByRole('region').map((region) => region.getAttribute('aria-label'))).toEqual(['라이브'])
  })

  it('should show live and offline channels together in server order when the 채널 tab is clicked', async () => {
    fetchFollowingMock.mockResolvedValue({ items: [channel(12, '연필깎이', true), channel(11, '스쿼트왕')], hasMore: false })
    renderPage()
    await screen.findByText('연필깎이')

    fireEvent.click(screen.getByRole('button', { name: '채널' }))

    expect(linksIn('채널')).toEqual(['/channels/12', '/channels/11'])
  })

  it('should open the 채널 tab when 전체보기 of 오프라인 is clicked', async () => {
    fetchFollowingMock.mockResolvedValue({ items: [channel(11, '스쿼트왕')], hasMore: false })
    renderPage()
    await screen.findByText('스쿼트왕')

    fireEvent.click(within(section('오프라인')).getByRole('button', { name: '전체보기' }))

    expect(screen.getByRole('button', { name: '채널' }).getAttribute('aria-pressed')).toBe('true')
  })

  it('should show LIVE and the broadcast title for a live channel', async () => {
    fetchFollowingMock.mockResolvedValue({ items: [channel(12, '연필깎이', true, '그림 그리면서 수다')], hasMore: false })
    renderPage()
    await screen.findByText('연필깎이')

    expect(within(itemOf('연필깎이')).getAllByText(/^(LIVE|그림 그리면서 수다)$/).map((el) => el.textContent)).toEqual([
      'LIVE',
      '그림 그리면서 수다',
    ])
  })

  it('should not show LIVE or the title for an offline channel', async () => {
    fetchFollowingMock.mockResolvedValue({ items: [channel(11, '스쿼트왕', false, '아침 운동')], hasMore: false })
    renderPage()
    await screen.findByText('스쿼트왕')

    expect(within(itemOf('스쿼트왕')).queryAllByText(/^(LIVE|아침 운동)$/)).toEqual([])
  })

  it('should go to the channel page when a channel is clicked', async () => {
    fetchFollowingMock.mockResolvedValue({ items: [channel(12, '연필깎이', true)], hasMore: false })
    renderPage()

    fireEvent.click(await screen.findByText('연필깎이'))

    expect(await screen.findByText('채널 화면')).not.toBeNull()
  })

  it('should append the next channels fetched with offset 20 when 더 보기 is clicked', async () => {
    const first = Array.from({ length: 20 }, (_, i) => channel(100 + i, `첫묶음${i}`))
    fetchFollowingMock.mockImplementation(async (offset) =>
      offset === 20 ? { items: [channel(200, '스물한번째')], hasMore: false } : { items: first, hasMore: true },
    )
    renderPage()

    fireEvent.click(await screen.findByRole('button', { name: '더 보기' }))
    await screen.findByText('스물한번째')

    expect(within(section('오프라인')).getAllByRole('listitem')).toHaveLength(21)
  })

  it('should show 팔로우한 채널이 없습니다 when the member follows no channel', async () => {
    fetchFollowingMock.mockResolvedValue({ items: [], hasMore: false })
    renderPage()

    expect(await screen.findByText('팔로우한 채널이 없습니다.')).not.toBeNull()
  })

  it('should not show 더 보기 when hasMore is false', async () => {
    fetchFollowingMock.mockResolvedValue({ items: [channel(13, '공부하는곰')], hasMore: false })
    renderPage()
    await screen.findByText('공부하는곰')

    expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull()
  })

  it('should go to the login page when the following list returns 401', async () => {
    fetchFollowingMock.mockRejectedValue(new ApiError(401, null))
    renderPage()

    expect(await screen.findByText('로그인 화면')).not.toBeNull()
  })
})
