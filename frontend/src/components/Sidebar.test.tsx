import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter, Outlet, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client.ts'
import { fetchFollowing } from '../api/follows.ts'
import { fetchMe } from '../api/members.ts'
import FollowingPage from '../pages/FollowingPage.tsx'
import { SAMPLE_CATEGORIES } from '../pages/sampleHome.ts'
import Sidebar from './Sidebar.tsx'

vi.mock('../api/follows.ts', () => ({ fetchFollowing: vi.fn() }))
vi.mock('../api/members.ts', () => ({ fetchMe: vi.fn() }))

const fetchFollowingMock = vi.mocked(fetchFollowing)
const fetchMeMock = vi.mocked(fetchMe)

function logIn() {
  fetchMeMock.mockResolvedValue({ id: 1, email: 'viewer@example.com', nickname: '시청자', role: 'MEMBER' })
}

function region(name: string): HTMLElement {
  return screen.getByRole('region', { name })
}

// 사이드바 + 메인 칸. 팔로잉 화면은 진짜 컴포넌트, 로그인 화면은 표시만
function renderWithSidebar() {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MemoryRouter>
        <Routes>
          <Route
            element={
              <>
                <Sidebar collapsed={false} open={false} onClose={() => {}} />
                <Outlet />
              </>
            }
          >
            <Route index element={<p>홈 화면</p>} />
            <Route path="following" element={<FollowingPage />} />
            <Route path="categories" element={<p>카테고리 화면</p>} />
            <Route path="login" element={<p>로그인 화면</p>} />
          </Route>
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

function followingMenu(): HTMLElement {
  return screen.getByText('팔로잉', { selector: `span:first-of-type` }).closest('a, button') as HTMLElement
}

beforeEach(() => {
  fetchFollowingMock.mockReset()
  // 기본은 비로그인
  fetchMeMock.mockReset()
  fetchMeMock.mockRejectedValue(new ApiError(401, null))
})

afterEach(cleanup)

describe('Sidebar', () => {
  it('should open the following page when 팔로잉 is clicked', async () => {
    fetchFollowingMock.mockResolvedValue({
      items: [{ channelId: 12, name: '연필깎이', live: false, title: '연필깎이의 방송' }],
      hasMore: false,
    })
    renderWithSidebar()

    fireEvent.click(followingMenu())

    expect(await screen.findByText('연필깎이')).not.toBeNull()
  })

  it('should go to the login page when a visitor who is not logged in clicks 팔로잉', async () => {
    fetchFollowingMock.mockRejectedValue(new ApiError(401, null))
    renderWithSidebar()

    fireEvent.click(followingMenu())

    expect(await screen.findByText('로그인 화면')).not.toBeNull()
  })

  it('should open the categories page when 카테고리 is clicked', async () => {
    renderWithSidebar()

    fireEvent.click(screen.getAllByText('카테고리')[0])

    expect(await screen.findByText('카테고리 화면')).not.toBeNull()
  })

  it('should list followed channels in server order with the title of a live channel', async () => {
    logIn()
    fetchFollowingMock.mockResolvedValue({
      items: [
        { channelId: 12, name: '연필깎이', live: true, title: '그림 그리면서 수다' },
        { channelId: 11, name: '스쿼트왕', live: false, title: '아침 운동' },
      ],
      hasMore: false,
    })
    renderWithSidebar()
    await screen.findByText('연필깎이')

    const links = within(region('팔로잉 채널'))
      .getAllByRole('link')
      .map((link) => [link.getAttribute('href'), link.textContent])
    expect(links).toEqual([
      ['/channels/12', '연필깎이그림 그리면서 수다'],
      ['/channels/11', '스쿼트왕'],
    ])
  })

  it('should not show 팔로잉 채널 to a visitor who is not logged in', async () => {
    renderWithSidebar()
    await screen.findByRole('region', { name: '인기 카테고리' })

    expect(screen.queryByRole('region', { name: '팔로잉 채널' })).toBeNull()
  })

  it('should hide the followed channels when 팔로잉 채널 접기 is clicked', async () => {
    logIn()
    fetchFollowingMock.mockResolvedValue({
      items: [{ channelId: 12, name: '연필깎이', live: false, title: '연필깎이의 방송' }],
      hasMore: false,
    })
    renderWithSidebar()
    await screen.findByText('연필깎이')

    fireEvent.click(screen.getByRole('button', { name: '팔로잉 채널 접기' }))

    expect(screen.queryByText('연필깎이')).toBeNull()
  })

  it('should show 팔로우한 채널이 없습니다 when the member follows no channel', async () => {
    logIn()
    fetchFollowingMock.mockResolvedValue({ items: [], hasMore: false })
    renderWithSidebar()

    expect(await screen.findByText('팔로우한 채널이 없습니다')).not.toBeNull()
  })

  it('should show the three categories with the most viewers first', () => {
    renderWithSidebar()

    const names = within(region('인기 카테고리'))
      .getAllByRole('listitem')
      .map((item) => item.querySelector('span span')?.textContent)
    expect(names).toEqual(['게임', '공부', 'talk'])
  })

  it('should show every category when 더보기 is clicked', () => {
    renderWithSidebar()

    fireEvent.click(within(region('인기 카테고리')).getByRole('button', { name: '더보기' }))

    expect(within(region('인기 카테고리')).getAllByRole('listitem')).toHaveLength(SAMPLE_CATEGORIES.length)
  })
})
