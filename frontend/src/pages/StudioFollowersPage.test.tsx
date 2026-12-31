import { focusManager, QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import type { ReactElement } from 'react'
import { MemoryRouter, Outlet, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { fetchMyChannel, type ChannelResponse } from '../api/channels.ts'
import { ApiError } from '../api/client.ts'
import { fetchFollowers, type FollowerItem } from '../api/follows.ts'
import { fetchMe, type MyInfoResponse } from '../api/members.ts'
import StudioFollowersPage from './StudioFollowersPage.tsx'

vi.mock('../api/channels.ts', () => ({ fetchMyChannel: vi.fn() }))
vi.mock('../api/follows.ts', () => ({ fetchFollowers: vi.fn() }))

const fetchMyChannelMock = vi.mocked(fetchMyChannel)
const fetchFollowersMock = vi.mocked(fetchFollowers)
const YESTERDAY = { nickname: '바다', followedAt: new Date(2026, 4, 10, 23, 59).toISOString() }
const TODAY = { nickname: '별빛', followedAt: new Date(2026, 4, 11, 0, 1).toISOString() }

const CHANNEL: ChannelResponse = {
  id: 7,
  name: '하늘',
  description: '',
  live: false,
  title: '하늘의 방송',
  demo: false,
  followerCount: 0,
  viewerCount: 0,
  category: null,
  tags: [],
  links: [],
  images: { profile: null, preview: null, banner: null },
}

function renderPage(followerCount: number, items: FollowerItem[] = [], hasMore = false) {
  fetchMyChannelMock.mockReset().mockResolvedValue({ ...CHANNEL, followerCount })
  fetchFollowersMock.mockReset().mockResolvedValue({ items, hasMore })
  return renderStudio(new QueryClient(), 17)
}

function renderStudio(client: QueryClient, id: number) {
  return renderStudioRoute(client, <Outlet context={streamer(id)} />)
}

function streamer(id: number): MyInfoResponse {
  return { id, email: 'streamer@example.test', nickname: '스트리머', role: 'STREAMER', profileImage: null }
}

function renderStudioRoute(client: QueryClient, layout: ReactElement) {
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <Routes>
          <Route element={layout}>
            <Route index element={<StudioFollowersPage />} />
          </Route>
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

function browserToday() {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date(2026, 4, 11, 0, 2))
}

function nicknameInput() {
  return screen.getByRole('textbox', { name: '팔로워 닉네임' })
}

afterEach(() => {
  cleanup()
  focusManager.setFocused(undefined)
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

describe('StudioFollowersPage', () => {
  it('should show my channel follower count', async () => {
    renderPage(1234)

    expect(await screen.findByText('1,234')).not.toBeNull()
  })

  it('should say it is quiet when there are no followers', async () => {
    renderPage(0)

    expect(await screen.findByText('아직은 고요합니다..')).not.toBeNull()
  })

  it('should show follower names dates and durations without an action column', async () => {
    browserToday()
    renderPage(1, [YESTERDAY])

    const row = await screen.findByRole('row', { name: '바다 2026.05.10 2일' })
    expect(within(row).getAllByRole('cell').map((cell) => cell.textContent)).toEqual(['바다', '2026.05.10', '2일'])
    expect(screen.getAllByRole('columnheader').map((header) => header.textContent)).toEqual(['닉네임', '팔로우 등록일', '기간'])
    expect(screen.queryByText('아직은 고요합니다..')).toBeNull()
  })

  it('should show one day for a follow earlier today', async () => {
    browserToday()
    renderPage(1, [TODAY])

    expect(await screen.findByRole('row', { name: '별빛 2026.05.11 1일' })).not.toBeNull()
  })

  it('should append the next page using the displayed follower count as offset', async () => {
    renderPage(2, [TODAY], true)
    const more = await screen.findByRole('button', { name: '더 보기' })
    fetchFollowersMock.mockResolvedValueOnce({ items: [YESTERDAY], hasMore: false })

    fireEvent.click(more)

    await screen.findByText(YESTERDAY.nickname)
    expect(fetchFollowersMock.mock.calls[1].slice(0, 3)).toEqual([1, '', expect.any(AbortSignal)])
    const table = screen.getByRole('table', { name: '팔로워 목록' })
    expect(within(table).getAllByRole('row').slice(1).map((row) => within(row).getAllByRole('cell')[0].textContent))
      .toEqual([TODAY.nickname, YESTERDAY.nickname])
    expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull()
  })

  it('should submit a trimmed nickname and start again at offset zero', async () => {
    renderPage(3, [TODAY], true)
    const more = await screen.findByRole('button', { name: '더 보기' })
    fetchFollowersMock.mockResolvedValueOnce({ items: [YESTERDAY], hasMore: false })
    fireEvent.click(more)
    await screen.findByText(YESTERDAY.nickname)
    fetchFollowersMock.mockResolvedValueOnce({ items: [{ ...TODAY, nickname: '랭커' }], hasMore: false })

    fireEvent.change(nicknameInput(), { target: { value: ' 랭 ' } })
    fireEvent.click(screen.getByRole('button', { name: '검색' }))

    expect(await screen.findByText('랭커')).not.toBeNull()
    expect(fetchFollowersMock.mock.calls[2].slice(0, 3)).toEqual([0, '랭', expect.any(AbortSignal)])
    expect(screen.queryByText(TODAY.nickname)).toBeNull()
    expect(screen.queryByText(YESTERDAY.nickname)).toBeNull()
  })

  it('should restart from offset zero on repeated search submissions', async () => {
    renderPage(2, [TODAY], true)
    const more = await screen.findByRole('button', { name: '더 보기' })
    fetchFollowersMock.mockResolvedValueOnce({ items: [YESTERDAY], hasMore: false })
    fireEvent.click(more)
    await screen.findByText(YESTERDAY.nickname)
    fetchFollowersMock.mockResolvedValueOnce({ items: [{ ...TODAY, nickname: '다시조회' }], hasMore: false })

    fireEvent.submit(screen.getByRole('search'))

    expect(await screen.findByText('다시조회')).not.toBeNull()
    expect(fetchFollowersMock.mock.calls[2].slice(0, 3)).toEqual([0, '', expect.any(AbortSignal)])
    expect(screen.queryByText(YESTERDAY.nickname)).toBeNull()
  })

  it('should keep editing a nickname local until the form is submitted', async () => {
    renderPage(1, [TODAY])
    await screen.findByText(TODAY.nickname)
    expect(fetchFollowersMock).toHaveBeenCalledTimes(1)

    await act(async () => {
      fireEvent.change(nicknameInput(), { target: { value: '랭' } })
    })

    expect(fetchFollowersMock).toHaveBeenCalledTimes(1)
    expect(screen.getByText(TODAY.nickname)).not.toBeNull()
  })

  it('should show the search empty state when no nickname matches', async () => {
    renderPage(1, [TODAY])
    await screen.findByText(TODAY.nickname)
    fetchFollowersMock.mockResolvedValueOnce({ items: [], hasMore: false })

    fireEvent.change(nicknameInput(), { target: { value: '검색어' } })
    fireEvent.click(screen.getByRole('button', { name: '검색' }))

    expect(await screen.findByText('검색 결과가 없습니다.')).not.toBeNull()
    expect(screen.queryByText('아직은 고요합니다..')).toBeNull()
  })

  it('should not show cached followers from a previous studio account', async () => {
    const client = new QueryClient()
    fetchMyChannelMock.mockReset().mockResolvedValue({ ...CHANNEL, followerCount: 1 })
    fetchFollowersMock.mockReset().mockResolvedValueOnce({ items: [TODAY], hasMore: false })
    const first = renderStudio(client, 17)
    await screen.findByText(TODAY.nickname)
    first.unmount()

    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, id: 9, followerCount: 3 })
    fetchFollowersMock.mockImplementation(() => new Promise(() => {}))
    renderStudio(client, 18)

    await waitFor(() => expect(fetchFollowersMock).toHaveBeenCalledTimes(2))
    expect(screen.queryByText(TODAY.nickname)).toBeNull()
  })

  it('should keep the page and still search when a channel refetch fails', async () => {
    fetchMyChannelMock.mockReset().mockResolvedValue({ ...CHANNEL, followerCount: 1 })
    fetchFollowersMock.mockReset().mockResolvedValue({ items: [TODAY], hasMore: false })
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    renderStudio(client, 17)
    await screen.findByText(TODAY.nickname)
    fetchMyChannelMock.mockRejectedValue(new ApiError(502, null))
    await act(async () => {
      await client.invalidateQueries({ queryKey: ['myChannel', 17] })
      await new Promise((resolve) => setTimeout(resolve, 0))
    })
    fetchFollowersMock.mockResolvedValue({ items: [YESTERDAY], hasMore: false })

    fireEvent.change(nicknameInput(), { target: { value: YESTERDAY.nickname } })
    fireEvent.click(screen.getByRole('button', { name: '검색' }))

    expect(await screen.findByText(YESTERDAY.nickname)).not.toBeNull()
  })

  it("should keep the new account's followers out of the previous account's cache when a focus-triggered follower request finishes before the refreshed session identity", async () => {
    function StudioSession() {
      const me = useQuery({ queryKey: ['me'], queryFn: fetchMe })
      return me.data && <Outlet context={me.data} />
    }

    let account = 17
    let resolveAccount!: (response: Response) => void
    const refreshingAccount = new Promise<Response>((resolve) => { resolveAccount = resolve })
    const followerRequests: { account: number; expected: string | null; status: number }[] = []
    const client = new QueryClient()
    vi.stubGlobal('fetch', vi.fn<typeof fetch>(async (path, init) => {
      const url = new URL(String(path), 'https://example.test')
      if (url.pathname === '/api/members/me') {
        return account === 17 ? Response.json(streamer(17)) : refreshingAccount
      }
      const expected = new Headers(init?.headers).get('X-Studio-Member-Id')
      const status = expected !== null && expected !== String(account) ? 403 : 200
      followerRequests.push({ account, expected, status })
      return status === 403
        ? Response.json({ code: 'FORBIDDEN' }, { status })
        : Response.json({ items: [account === 17 ? TODAY : YESTERDAY], hasMore: false })
    }))
    const api = await vi.importActual<typeof import('../api/follows.ts')>('../api/follows.ts')
    fetchMyChannelMock.mockReset().mockResolvedValue({ ...CHANNEL, followerCount: 1 })
    fetchFollowersMock.mockReset().mockImplementation(api.fetchFollowers)
    focusManager.setFocused(false)
    renderStudioRoute(client, <StudioSession />)
    await screen.findByText(TODAY.nickname)

    account = 18
    await act(async () => { focusManager.setFocused(true) })

    try {
      await waitFor(() => expect(followerRequests).toHaveLength(2))
      const previousAccountKey = ['studio-followers', 17, '']
      await waitFor(() => expect(client.isFetching({ queryKey: previousAccountKey, exact: true })).toBe(0))
      expect(client.isFetching({ queryKey: ['me'], exact: true })).toBe(1)
      expect(client.getQueryData(previousAccountKey)).toMatchObject({ pages: [{ items: [TODAY] }] })
      expect(followerRequests[1]).toEqual({ account: 18, expected: '17', status: 403 })
      expect(screen.queryByText(YESTERDAY.nickname)).toBeNull()
    } finally {
      resolveAccount(Response.json(streamer(18)))
    }

    expect(await screen.findByText(YESTERDAY.nickname)).not.toBeNull()
  })
})

describe('fetchFollowers', () => {
  it('should encode the search parameters on the studio followers path', async () => {
    const { fetchFollowers: fetchFromApi } = await vi.importActual<typeof import('../api/follows.ts')>('../api/follows.ts')
    const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(new Response('{"items":[],"hasMore":false}'))
    vi.stubGlobal('fetch', fetchMock)
    const signal = new AbortController().signal

    await fetchFromApi(20, '랭 &+', signal)

    expect(fetchMock).toHaveBeenCalledOnce()
    const [path, init] = fetchMock.mock.calls[0]
    const url = new URL(String(path), 'http://example.test')
    expect(url.pathname).toBe('/api/studio/followers')
    expect([...url.searchParams]).toEqual([['offset', '20'], ['nickname', '랭 &+']])
    expect(init?.signal).toBe(signal)
  })
})
