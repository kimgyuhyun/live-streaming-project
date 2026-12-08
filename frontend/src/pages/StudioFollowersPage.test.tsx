import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter, Outlet, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { fetchMyChannel, type ChannelResponse } from '../api/channels.ts'
import { fetchFollowers, type FollowerItem } from '../api/follows.ts'
import type { MemberResponse } from '../api/members.ts'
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
}

function renderPage(followerCount: number, items: FollowerItem[] = [], hasMore = false) {
  fetchMyChannelMock.mockReset().mockResolvedValue({ ...CHANNEL, followerCount })
  fetchFollowersMock.mockReset().mockResolvedValue({ items, hasMore })
  return renderStudio(new QueryClient(), 17)
}

function renderStudio(client: QueryClient, id: number) {
  const member: MemberResponse = { id, email: 'streamer@example.test', nickname: '스트리머', role: 'STREAMER' }
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <Routes>
          <Route element={<Outlet context={member} />}>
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
    expect(fetchFollowersMock).toHaveBeenNthCalledWith(2, 1, '', expect.any(AbortSignal))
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
    expect(fetchFollowersMock).toHaveBeenNthCalledWith(3, 0, '랭', expect.any(AbortSignal))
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
    expect(fetchFollowersMock).toHaveBeenNthCalledWith(3, 0, '', expect.any(AbortSignal))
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
