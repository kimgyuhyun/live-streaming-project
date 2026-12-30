import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter, Outlet, Route, Routes, useLocation } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchLiveCategories, type LiveCategory } from '../api/broadcasts.ts'
import { ApiError } from '../api/client.ts'
import { fetchFollowing } from '../api/follows.ts'
import { fetchMe } from '../api/members.ts'
import FollowingPage from '../pages/FollowingPage.tsx'
import Sidebar from './Sidebar.tsx'

vi.mock('../api/broadcasts.ts', () => ({ fetchLiveCategories: vi.fn() }))
vi.mock('../api/community.ts', () => ({ fetchFollowingPosts: async () => ({ items: [] }) }))
vi.mock('../api/follows.ts', () => ({ fetchFollowing: vi.fn() }))
vi.mock('../api/members.ts', () => ({ fetchMe: vi.fn() }))

const fetchFollowingMock = vi.mocked(fetchFollowing)
const fetchMeMock = vi.mocked(fetchMe)
const fetchLiveCategoriesMock = vi.mocked(fetchLiveCategories)

// 서버가 준 순서를 그대로 쓰는지 보려고 시청자 수 순으로 두지 않는다
const TWELVE: LiveCategory[] = [
  { categoryId: 43, name: '저스트 채팅', viewerCount: 28310, liveCount: 171 },
  { categoryId: 44, name: '음악', viewerCount: 7, liveCount: 2 },
  { categoryId: 50, name: '공부', viewerCount: 9088, liveCount: 1240 },
  { categoryId: 46, name: '그림', viewerCount: 0, liveCount: 1 },
  { categoryId: 48, name: '운동', viewerCount: 5, liveCount: 1 },
  { categoryId: 1, name: '리그 오브 레전드', viewerCount: 6, liveCount: 1 },
  { categoryId: 45, name: '먹방', viewerCount: 4, liveCount: 1 },
  { categoryId: 47, name: 'ASMR', viewerCount: 3, liveCount: 1 },
  { categoryId: 49, name: '여행', viewerCount: 2, liveCount: 1 },
  { categoryId: 52, name: '기타', viewerCount: 1, liveCount: 1 },
  { categoryId: 27, name: 'VRChat', viewerCount: 1, liveCount: 1 },
  { categoryId: 29, name: '마인크래프트', viewerCount: 1, liveCount: 1 },
]

function logIn() {
  fetchMeMock.mockResolvedValue({ id: 1, email: 'viewer@example.com', nickname: '시청자', role: 'MEMBER', profileImage: null })
}

function region(name: string): HTMLElement {
  return screen.getByRole('region', { name })
}

// 지금 주소를 글자로 보인다
function Address() {
  const { pathname, search } = useLocation()
  return <p>{pathname + search}</p>
}

// 인기 카테고리 줄의 글자. 숫자가 올 때까지 기다린다
async function categoryRows(): Promise<(string | null)[]> {
  const rows = await within(region('인기 카테고리')).findAllByRole('listitem')
  return rows.map((row) => row.textContent)
}

// 사이드바 + 메인 칸. 팔로잉 화면은 진짜 컴포넌트, 로그인 화면은 표시만
function renderWithSidebar({ open = false, onClose = () => {} } = {}) {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MemoryRouter>
        <Routes>
          <Route
            element={
              <>
                <Sidebar collapsed={false} open={open} onClose={onClose} />
                <Outlet />
              </>
            }
          >
            <Route index element={<p>홈 화면</p>} />
            <Route path="following" element={<FollowingPage />} />
            <Route path="categories" element={<p>카테고리 화면</p>} />
            <Route path="lives" element={<Address />} />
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
  fetchLiveCategoriesMock.mockReset()
  fetchLiveCategoriesMock.mockResolvedValue([])
})

afterEach(cleanup)

describe('Sidebar', () => {
  it('should show the profile image of a followed channel', async () => {
    logIn()
    fetchFollowingMock.mockResolvedValue({
      items: [{ channelId: 12, name: '연필깎이', live: false, title: '연필깎이의 방송', profileImage: 'pencil', previewImage: null }],
      hasMore: false,
    })
    renderWithSidebar()

    const row = await within(await screen.findByRole('region', { name: '팔로잉 채널' })).findByRole('listitem')
    expect(row.querySelector('img')?.getAttribute('src')).toBe('/images/pencil.jpg')
  })

  it('should open the following page when 팔로잉 is clicked', async () => {
    fetchFollowingMock.mockResolvedValue({
      items: [{ channelId: 12, name: '연필깎이', live: false, title: '연필깎이의 방송', profileImage: null, previewImage: null }],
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
        { channelId: 12, name: '연필깎이', live: true, title: '그림 그리면서 수다', profileImage: null, previewImage: null },
        { channelId: 11, name: '스쿼트왕', live: false, title: '아침 운동', profileImage: null, previewImage: null },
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
      items: [{ channelId: 12, name: '연필깎이', live: false, title: '연필깎이의 방송', profileImage: null, previewImage: null }],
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

  it('should show the first three categories in server order with viewer count and live count when 12 are live', async () => {
    fetchLiveCategoriesMock.mockResolvedValue(TWELVE)
    renderWithSidebar()

    expect(await categoryRows()).toEqual([
      '저스트 채팅171개 방송28,310',
      '음악2개 방송7',
      '공부1,240개 방송9,088',
    ])
  })

  it('should show ten categories when 더보기 is clicked and 12 are live', async () => {
    fetchLiveCategoriesMock.mockResolvedValue(TWELVE)
    renderWithSidebar()

    fireEvent.click(await within(region('인기 카테고리')).findByRole('button', { name: '더보기' }))

    const rows = await categoryRows()
    expect(rows).toHaveLength(10)
    expect(rows[9]).toBe('기타1개 방송1')
  })

  it('should open the lives filtered by that category and close the drawer when a category row is clicked', async () => {
    fetchLiveCategoriesMock.mockResolvedValue(TWELVE)
    const onClose = vi.fn()
    renderWithSidebar({ open: true, onClose })

    fireEvent.click(await within(region('인기 카테고리')).findByText('음악'))

    expect(screen.getByText('/lives?categoryId=44')).not.toBeNull()
    expect(onClose).toHaveBeenCalledTimes(1)
  })

  it('should leave out only the viewer count of a category row when the response has no viewerCount', async () => {
    fetchLiveCategoriesMock.mockResolvedValue([{ categoryId: 44, name: '음악', liveCount: 2 }])
    renderWithSidebar()

    expect(await categoryRows()).toEqual(['음악2개 방송'])
  })

  it('should not show 더보기 when exactly three categories are live', async () => {
    fetchLiveCategoriesMock.mockResolvedValue(TWELVE.slice(0, 3))
    renderWithSidebar()

    expect(await categoryRows()).toHaveLength(3)
    expect(screen.queryByRole('button', { name: '더보기' })).toBeNull()
  })

  it('should show the fourth category after 더보기 is clicked when four categories are live', async () => {
    fetchLiveCategoriesMock.mockResolvedValue(TWELVE.slice(0, 4))
    renderWithSidebar()

    fireEvent.click(await within(region('인기 카테고리')).findByRole('button', { name: '더보기' }))

    expect((await categoryRows())[3]).toBe('그림1개 방송0')
  })

  it('should hide the failure notice when 인기 카테고리 is folded', async () => {
    fetchLiveCategoriesMock.mockRejectedValue(new ApiError(503, null))
    renderWithSidebar()
    await within(region('인기 카테고리')).findByText('카테고리 숫자를 불러오지 못했습니다')

    fireEvent.click(screen.getByRole('button', { name: '인기 카테고리 접기' }))

    expect(screen.queryByText('카테고리 숫자를 불러오지 못했습니다')).toBeNull()
  })
})
