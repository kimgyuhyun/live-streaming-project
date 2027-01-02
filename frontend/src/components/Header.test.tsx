import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { logout } from '../api/auth.ts'
import { ApiError } from '../api/client.ts'
import { fetchStudioTerms } from '../api/studioTerms.ts'
import { fetchMe } from '../api/members.ts'
import SearchPage from '../pages/SearchPage.tsx'
import { FakeEventSource } from './fakeEventSource.ts'
import Header from './Header.tsx'

vi.mock('../api/notifications.ts', () => ({
  fetchUnreadNotifications: vi.fn(async () => ({ broadcastIds: [] })),
}))

vi.mock('../api/members.ts', () => ({
  fetchMe: vi.fn(async () => ({ id: 1, email: 's@example.test', nickname: '하늘', role: 'STREAMER', profileImage: null })),
}))
vi.mock('../api/auth.ts', () => ({ logout: vi.fn() }))
vi.mock('../api/studioTerms.ts', () => ({
  fetchStudioTerms: vi.fn(async () => ({ agreed: false })),
  agreeStudioTerms: vi.fn(),
}))

const LOGOUT_FAILED = '로그아웃하지 못했습니다. 잠시 후 다시 시도해 주세요'

beforeEach(() => vi.stubGlobal('EventSource', FakeEventSource))
afterEach(cleanup)

describe('Header', () => {
  it('should show my profile image on the menu button', async () => {
    vi.mocked(fetchMe).mockResolvedValueOnce({
      id: 1, email: 's@example.test', nickname: '하늘', role: 'STREAMER', profileImage: 'mine',
    })
    renderWithRoutes()

    const menu = await screen.findByRole('button', { name: '내 메뉴' })
    await waitFor(() => expect(menu.querySelector('img')?.getAttribute('src')).toBe('/images/mine.jpg'))
  })

  it('should load trimmed search only after enter or button submission', async () => {
    for (const submit of [
      () => fireEvent.submit(screen.getByRole('search')),
      () => fireEvent.click(screen.getByRole('button', { name: '검색' })),
    ]) {
      const fetchSearch = renderAnonymousSearch()
      fireEvent.change(screen.getByRole('searchbox'), { target: { value: '  rank  ' } })
      expect(screen.getByTestId('location').textContent).toBe('/')
      expect(fetchSearch).not.toHaveBeenCalled()
      submit()
      expect(screen.getByTestId('location').textContent).toBe('/search?q=rank')
      await screen.findByText('검색 결과가 없습니다.')
      expect(fetchSearch.mock.calls.map(([url]) => url).filter((url) => url.includes('/search/channels?')))
        .toEqual(['/api/search/channels?q=rank&offset=0'])
      cleanup()
    }
  })

  it('should open search from the icon and submit from the opened form', async () => {
    const fetchSearch = renderAnonymousSearch()
    const opener = screen.getByRole('button', { name: '검색창 열기' })
    expect(opener.getAttribute('aria-expanded')).toBe('false')
    fireEvent.click(opener)
    const input = screen.getByRole('searchbox')
    expect(document.activeElement).toBe(input)
    fireEvent.change(input, { target: { value: 'rank' } })
    fireEvent.click(screen.getByRole('button', { name: '검색' }))
    expect(screen.getByTestId('location').textContent).toBe('/search?q=rank')
    await screen.findByText('검색 결과가 없습니다.')
    expect(fetchSearch.mock.calls.map(([url]) => url).filter((url) => url.includes('/search/channels?')))
      .toEqual(['/api/search/channels?q=rank&offset=0'])
  })

  it('should describe channel and broadcast search and submit the same normalized query to both endpoints when the viewer submits a valid search', async () => {
    const fetchSearch = renderAnonymousSearch()
    const input = screen.getByRole('searchbox')
    fireEvent.change(input, { target: { value: '  rank  ' } })
    fireEvent.submit(screen.getByRole('search'))
    await screen.findByText('검색 결과가 없습니다.')
    expect(fetchSearch.mock.calls.map(([url]) => url).sort()).toEqual([
      '/api/search/broadcasts?q=rank', '/api/search/channels?q=rank&offset=0',
    ])
    expect(input.getAttribute('placeholder')).toMatch(/방송.*채널|채널.*방송/)
  })

  async function submitGuestQuery(q: string) {
    const fetchSearch = renderAnonymousSearch()
    fireEvent.change(screen.getByRole('searchbox'), { target: { value: `  ${q}  ` } })
    fireEvent.submit(screen.getByRole('search'))
    await screen.findByText('검색 결과가 없습니다.')
    expect(fetchSearch.mock.calls.map(([url]) => url).sort()).toEqual([
      `/api/search/broadcasts?q=${encodeURIComponent(q)}`, `/api/search/channels?q=${encodeURIComponent(q)}&offset=0`,
    ])
  }

  it('should search both groups as a guest when submitting one trimmed character', async () => {
    await submitGuestQuery('롤'.repeat(1))
  })

  it('should search both groups as a guest when submitting two trimmed characters', async () => {
    await submitGuestQuery('롤'.repeat(2))
  })

  it('should search both groups as a guest when submitting twenty nine trimmed characters', async () => {
    await submitGuestQuery('롤'.repeat(29))
  })

  it('should search both groups as a guest when submitting thirty trimmed characters', async () => {
    await submitGuestQuery('롤'.repeat(30))
  })

  it('should block navigation and both requests with one to thirty guidance when submitting whitespace or thirty one characters', () => {
    const fetchSearch = renderAnonymousSearch()
    for (const q of ['   ', 'x'.repeat(31)]) {
      fireEvent.change(screen.getByRole('searchbox'), { target: { value: q } })
      fireEvent.submit(screen.getByRole('search'))
      expect(screen.getByRole('alert').textContent).toContain('1~30자')
      expect(screen.getByTestId('location').textContent).toBe('/')
      expect(fetchSearch).not.toHaveBeenCalled()
    }
  })

  it('should keep the current location and show guidance for invalid submissions', async () => {
    const fetchSearch = renderAnonymousSearch()
    for (const q of ['  ', 'x'.repeat(31)]) {
      fireEvent.change(screen.getByRole('searchbox'), { target: { value: q } })
      fireEvent.submit(screen.getByRole('search'))
      expect(screen.getByRole('alert').textContent).toContain('1~30자')
      expect(screen.getByTestId('location').textContent).toBe('/')
      expect(fetchSearch).not.toHaveBeenCalled()
    }
  })

  it('should show the terms popup when a streamer who has not agreed clicks 스튜디오', async () => {
    render(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter>
          <Header menuExpanded onMenuClick={() => {}} />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    fireEvent.click(await screen.findByText('스튜디오'))

    expect(await screen.findByRole('dialog', { name: '약관 동의' })).not.toBeNull()
  })

  it('should link the wallet icon to my points page', async () => {
    renderWithRoutes()

    expect((await screen.findByRole('link', { name: '내 포인트' })).getAttribute('href')).toBe('/me/points')
  })

  it('should show 스튜디오 above 내 채널 in the profile menu', async () => {
    renderWithRoutes()

    fireEvent.click(await screen.findByRole('button', { name: '내 메뉴' }))

    const items = Array.from(menuOf(screen.getByText('내 채널')).querySelectorAll('a, button'))
    expect(items.map((item) => item.textContent)).toEqual(['스튜디오', '내 채널', '로그아웃'])
  })

  it('should drop every cached value of the member when the member logs out', async () => {
    const queryClient = new QueryClient()
    queryClient.setQueryData(['myChannel'], { name: '하늘의 채널' })
    renderWithRoutes(queryClient)
    fireEvent.click(await screen.findByRole('button', { name: '내 메뉴' }))

    fireEvent.click(screen.getByRole('button', { name: '로그아웃' }))

    await waitFor(() => expect(queryClient.getQueryData(['myChannel'])).toBeUndefined())
  })

  it('should keep the public channel being watched when the member logs out', async () => {
    const queryClient = new QueryClient()
    queryClient.setQueryData(['channel', 7], { id: 7, live: true })
    queryClient.setQueryData(['myChannel'], { name: '하늘의 채널' })
    renderWithRoutes(queryClient)
    fireEvent.click(await screen.findByRole('button', { name: '내 메뉴' }))

    fireEvent.click(screen.getByRole('button', { name: '로그아웃' }))

    await waitFor(() => expect(queryClient.getQueryData(['myChannel'])).toBeUndefined())
    expect(queryClient.getQueryData(['channel', 7])).toEqual({ id: 7, live: true })
  })

  it('should show the failure and let me press 로그아웃 again when logging out fails', async () => {
    vi.mocked(logout).mockRejectedValueOnce(new ApiError(503, null))
    renderWithRoutes()
    fireEvent.click(await screen.findByRole('button', { name: '내 메뉴' }))

    fireEvent.click(screen.getByRole('button', { name: '로그아웃' }))

    expect((await screen.findByRole('alert')).textContent).toBe(LOGOUT_FAILED)
    expect(screen.getByRole('button', { name: '로그아웃' })).toHaveProperty('disabled', false)
  })

  it('should fail at once instead of waiting when logging out while offline', async () => {
    renderWithRoutes()
    fireEvent.click(await screen.findByRole('button', { name: '내 메뉴' }))
    vi.mocked(logout).mockRejectedValueOnce(new TypeError('Failed to fetch'))
    onlineManager.setOnline(false)
    try {
      fireEvent.click(screen.getByRole('button', { name: '로그아웃' }))

      expect((await screen.findByRole('alert')).textContent).toBe(LOGOUT_FAILED)
      expect(screen.getByRole('button', { name: '로그아웃' })).toHaveProperty('disabled', false)
    } finally {
      onlineManager.setOnline(true)
    }
  })

  it('should clear the failure and log out when 로그아웃 is pressed again and succeeds', async () => {
    const queryClient = new QueryClient()
    queryClient.setQueryData(['myChannel'], { name: '하늘의 채널' })
    vi.mocked(logout).mockRejectedValueOnce(new ApiError(503, null))
    renderWithRoutes(queryClient)
    fireEvent.click(await screen.findByRole('button', { name: '내 메뉴' }))
    fireEvent.click(screen.getByRole('button', { name: '로그아웃' }))
    await screen.findByRole('alert')
    let finish!: () => void
    vi.mocked(logout).mockReturnValueOnce(new Promise((resolve) => { finish = resolve }))

    fireEvent.click(screen.getByRole('button', { name: '로그아웃' }))

    await waitFor(() => expect(screen.queryByRole('alert')).toBeNull())
    expect(queryClient.getQueryData(['myChannel'])).toBeDefined()
    finish()
    await waitFor(() => expect(queryClient.getQueryData(['myChannel'])).toBeUndefined())
    expect(screen.queryByRole('button', { name: '로그아웃' })).toBeNull()
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('should not show the old logout failure when the menu is opened again', async () => {
    vi.mocked(logout).mockRejectedValueOnce(new ApiError(503, null))
    renderWithRoutes()
    fireEvent.click(await screen.findByRole('button', { name: '내 메뉴' }))
    fireEvent.click(screen.getByRole('button', { name: '로그아웃' }))
    await screen.findByRole('alert')

    fireEvent.mouseDown(document.body)
    expect(screen.queryByRole('button', { name: '로그아웃' })).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: '내 메뉴' }))

    expect(screen.getByRole('button', { name: '로그아웃' })).not.toBeNull()
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('should go to the studio from the profile menu when a streamer has agreed', async () => {
    vi.mocked(fetchStudioTerms).mockResolvedValueOnce({ agreed: true })
    renderWithRoutes()
    fireEvent.click(await screen.findByRole('button', { name: '내 메뉴' }))

    fireEvent.click(within(menuOf(screen.getByText('내 채널'))).getByRole('button', { name: '스튜디오' }))

    expect(await screen.findByText('스튜디오 화면')).not.toBeNull()
  })
})

function Location() {
  const { pathname, search } = useLocation()
  return <output data-testid="location">{pathname + search}</output>
}

function renderAnonymousSearch() {
  vi.mocked(fetchMe).mockRejectedValueOnce(new Error('401'))
  const fetchSearch = vi.fn(async (url: string) => Response.json(url.startsWith('/api/search/broadcasts?')
    ? { snapshot: null, items: [], hasMore: false, nextCursor: null }
    : { items: [], hasMore: false }))
  vi.stubGlobal('fetch', fetchSearch)
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter>
        <Header menuExpanded onMenuClick={() => {}} />
        <Location />
        <Routes>
          <Route path="/" element={null} />
          <Route path="/search" element={<SearchPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return fetchSearch
}

afterEach(() => vi.unstubAllGlobals())

function renderWithRoutes(queryClient = new QueryClient()) {
  render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={['/']}>
        <Header menuExpanded onMenuClick={() => {}} />
        <Routes>
          <Route path="/" element={null} />
          <Route path="/studio" element={<p>스튜디오 화면</p>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

// 프로필 메뉴 칸(내 채널 링크의 부모)
function menuOf(item: HTMLElement): HTMLElement {
  return item.parentElement as HTMLElement
}
