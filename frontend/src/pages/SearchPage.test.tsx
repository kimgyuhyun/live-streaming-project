import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { BroadcastItem } from '../api/broadcasts.ts'
import Header from '../components/Header.tsx'
import SearchPage from './SearchPage.tsx'

vi.mock('../api/members.ts', () => ({ fetchMe: vi.fn(async () => { throw new Error('401') }) }))

const offline = { channelId: 42, name: 'MyRank', followerCount: 17, live: false, profileImage: null }
const twenty = Array.from({ length: 20 }, (_, index) => ({
  channelId: index + 1, name: `채널 ${index + 1}`, followerCount: 20 - index, live: false, profileImage: null,
}))

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

function Location() {
  const { pathname, search } = useLocation()
  return <output data-testid="location">{pathname + search}</output>
}

function setup(
  responses: Response[] = [],
  entry = '/search?q=rank',
  broadcastResponses: (Response | Promise<Response>)[] = [],
  delayedChannel?: Promise<Response>,
) {
  const fetchSearch = vi.fn(async (url: string) => {
    if (url.startsWith('/api/search/broadcasts?')) return broadcastResponses.shift() ?? broadcastPage(null, [])
    return responses.shift() ?? delayedChannel ?? Response.json({ items: [], hasMore: false })
  })
  vi.stubGlobal('fetch', fetchSearch)
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={[entry]}>
        <Header menuExpanded onMenuClick={() => {}} />
        <Location />
        <Routes>
          <Route path="/" element={null} />
          <Route path="/search" element={<SearchPage />} />
          <Route path="/channels/:channelId" element={<p>채널 화면</p>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return fetchSearch
}

function channelRequests(fetchSearch: ReturnType<typeof setup>) {
  return fetchSearch.mock.calls.map(([url]) => url).filter((url) => url.startsWith('/api/search/channels?'))
}

function broadcastRequests(fetchSearch: ReturnType<typeof setup>) {
  return fetchSearch.mock.calls.map(([url]) => url).filter((url) => url.startsWith('/api/search/broadcasts?'))
}

const firstLive: BroadcastItem = {
  broadcastId: 101, channelId: 51, channelName: '게임 채널', title: '첫 방송',
  startedAt: '2026-12-17T09:00:00', viewerCount: 5, category: null, tags: [], profileImage: null, previewImage: null,
}
const lastLive = { ...firstLive, broadcastId: 102, channelId: 52, title: '마지막 방송' }
const newLive = { ...firstLive, broadcastId: 103, channelId: 53, title: '새 방송' }

function broadcastPage(snapshot: number | null, items: BroadcastItem[], nextCursor: string | null = null) {
  return Response.json({ snapshot, items, hasMore: nextCursor !== null, nextCursor })
}

function broadcastGroup() {
  return within(screen.getByRole('region', { name: '방송 중' }))
}

function channelGroup() {
  return within(screen.getByRole('region', { name: '채널' }))
}

function pendingResponse() {
  let resolve!: (response: Response) => void
  const promise = new Promise<Response>((finish) => { resolve = finish })
  return { promise, resolve }
}

function submit(q: string) {
  fireEvent.change(screen.getByRole('searchbox'), { target: { value: q } })
  fireEvent.click(screen.getByRole('button', { name: '검색' }))
}

describe('SearchPage', () => {
  it('should show the profile image in both the broadcast and the channel results', async () => {
    setup(
      [Response.json({ items: [{ ...offline, profileImage: 'found' }], hasMore: false })],
      '/search?q=rank',
      [broadcastPage(7, [{ ...firstLive, profileImage: 'owner' }])],
    )

    const card = (await broadcastGroup().findByText('첫 방송')).closest('li') as HTMLElement
    expect(card.querySelector('img[src="/images/owner.jpg"]')).not.toBeNull()
    const row = (await channelGroup().findByText('MyRank')).closest('li') as HTMLElement
    expect(row.querySelector('img')?.getAttribute('src')).toBe('/images/found.jpg')
  })

  it('should pass the preview image to the card in the broadcast results', async () => {
    setup([], '/search?q=rank', [broadcastPage(7, [{ ...firstLive, profileImage: 'owner', previewImage: 'stage' }])])

    const card = (await broadcastGroup().findByText('첫 방송')).closest('li') as HTMLElement
    expect(card.querySelector('img[src="/images/stage.jpg"]')).not.toBeNull()
  })

  it('should preserve Hangul and literal wildcard characters in the URL and API', async () => {
    const fetchSearch = setup([
      Response.json({ items: [], hasMore: false }),
      Response.json({ items: [], hasMore: false }),
    ], '/')
    submit('나다')
    await screen.findByText('검색 결과가 없습니다.')
    expect(screen.getByTestId('location').textContent).toBe('/search?q=%EB%82%98%EB%8B%A4')
    submit('%_')
    await screen.findByText('검색 결과가 없습니다.')
    expect(screen.getByTestId('location').textContent).toBe('/search?q=%25_')
    expect(channelRequests(fetchSearch)).toEqual([
      '/api/search/channels?q=%EB%82%98%EB%8B%A4&offset=0',
      '/api/search/channels?q=%25_&offset=0',
    ])
  })

  it('should show offline channel details and link to the channel', async () => {
    setup([Response.json({ items: [offline], hasMore: false })])
    const channel = await screen.findByRole('link', { name: 'MyRank' })
    expect(screen.getByText('팔로워 17명')).toBeTruthy()
    expect(screen.getByText('오프라인')).toBeTruthy()
    fireEvent.click(channel)
    expect(screen.getByText('채널 화면')).toBeTruthy()
    expect(screen.getByTestId('location').textContent).toBe('/channels/42')
  })

  it('should append one item at offset twenty and hide load more', async () => {
    const fetchSearch = setup([
      Response.json({ items: twenty, hasMore: true }),
      Response.json({ items: [offline], hasMore: false }),
    ])
    const more = await screen.findByRole('button', { name: '더 보기' })
    expect(screen.getAllByRole('link', { name: /^채널 \d/ })).toHaveLength(20)
    fireEvent.click(more)
    await screen.findByRole('link', { name: 'MyRank' })
    expect(screen.getAllByRole('link', { name: /^(채널 \d|MyRank)/ }).map((link) => link.textContent))
      .toEqual([...twenty.map((item) => item.name), 'MyRank'])
    expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull()
    expect(channelRequests(fetchSearch)).toEqual([
      '/api/search/channels?q=rank&offset=0', '/api/search/channels?q=rank&offset=20',
    ])
  })

  it('should clear old items and restart at offset zero after a new submission', async () => {
    const fetchSearch = setup([
      Response.json({ items: twenty, hasMore: true }),
      Response.json({ items: [offline], hasMore: false }),
      Response.json({ items: [], hasMore: false }),
    ])
    fireEvent.click(await screen.findByRole('button', { name: '더 보기' }))
    await screen.findByRole('link', { name: 'MyRank' })
    submit('missing')
    await screen.findByText('검색 결과가 없습니다.')
    expect(screen.queryByRole('link', { name: 'MyRank' })).toBeNull()
    expect(screen.queryByRole('link', { name: '채널 1' })).toBeNull()
    expect(channelRequests(fetchSearch)[2]).toBe('/api/search/channels?q=missing&offset=0')
  })

  it('should show guidance without fetching for an invalid direct URL', () => {
    for (const entry of ['/search', '/search?q=++', `/search?q=${'x'.repeat(31)}`]) {
      const fetchSearch = setup([], entry)
      expect(screen.getByRole('alert').textContent).toContain('1~30자')
      expect(fetchSearch).not.toHaveBeenCalled()
      cleanup()
    }
  })

  it('should show connection feedback when the online manager is set offline before the first channel search', async () => {
    const wasOnline = onlineManager.isOnline()
    onlineManager.setOnline(false)
    try {
      const fetchSearch = setup()
      expect(onlineManager.isOnline()).toBe(false)
      await screen.findByText('인터넷 연결을 기다리는 중입니다.')
      expect(fetchSearch).not.toHaveBeenCalled()
    } finally {
      cleanup()
      onlineManager.setOnline(wasOnline)
    }
  })

  it('should retry the first failed request at offset zero', async () => {
    const fetchSearch = setup([
      new Response(null, { status: 500 }),
      Response.json({ items: [offline], hasMore: false }),
    ])
    fireEvent.click(await screen.findByRole('button', { name: '재시도' }))
    await screen.findByRole('link', { name: 'MyRank' })
    expect(channelRequests(fetchSearch)).toEqual([
      '/api/search/channels?q=rank&offset=0', '/api/search/channels?q=rank&offset=0',
    ])
  })

  it('should keep items and retry a failed load more at the same offset', async () => {
    const fetchSearch = setup([
      Response.json({ items: twenty, hasMore: true }),
      new Response(null, { status: 500 }),
      Response.json({ items: [offline], hasMore: false }),
    ])
    fireEvent.click(await screen.findByRole('button', { name: '더 보기' }))
    const retry = await screen.findByRole('button', { name: '재시도' })
    expect(screen.getAllByRole('link', { name: /^채널 \d/ })).toHaveLength(20)
    fireEvent.click(retry)
    await screen.findByRole('link', { name: 'MyRank' })
    expect(screen.getAllByRole('link', { name: /^채널 \d/ })).toHaveLength(20)
    expect(channelRequests(fetchSearch)).toEqual([
      '/api/search/channels?q=rank&offset=0',
      '/api/search/channels?q=rank&offset=20',
      '/api/search/channels?q=rank&offset=20',
    ])
  })

  it('should show the broadcast card above channels and navigate to that channel when the card is clicked', async () => {
    setup([Response.json({ items: [offline], hasMore: false })], undefined, [broadcastPage(7, [firstLive])])
    const card = await screen.findByRole('link', { name: /첫 방송/ })
    const channel = await screen.findByRole('link', { name: 'MyRank' })
    expect(card.compareDocumentPosition(channel) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(within(card).getByText('LIVE')).toBeTruthy()
    expect(within(card).getByText('게임 채널')).toBeTruthy()
    fireEvent.click(card)
    expect(screen.getByText('채널 화면')).toBeTruthy()
    expect(screen.getByTestId('location').textContent).toBe('/channels/51')
  })

  it('should append the old snapshot continuation without fetching channels and load more channels without fetching broadcasts when the two controls are used', async () => {
    const fetchSearch = setup([
      Response.json({ items: twenty, hasMore: true }),
      Response.json({ items: [offline], hasMore: false }),
    ], undefined, [broadcastPage(7, [firstLive], 'rank:7:5:position'), broadcastPage(7, [lastLive])])
    await screen.findByText('첫 방송')
    fireEvent.click(broadcastGroup().getByRole('button', { name: '더 보기' }))
    await screen.findByText('마지막 방송')
    expect(broadcastGroup().getAllByRole('heading', { level: 3 }).map((node) => node.textContent))
      .toEqual(['첫 방송', '마지막 방송'])
    expect(channelRequests(fetchSearch)).toEqual(['/api/search/channels?q=rank&offset=0'])
    fireEvent.click(channelGroup().getByRole('button', { name: '더 보기' }))
    await screen.findByText('MyRank')
    expect(broadcastRequests(fetchSearch)).toEqual([
      '/api/search/broadcasts?q=rank', '/api/search/broadcasts?q=rank&cursor=rank%3A7%3A5%3Aposition',
    ])
    expect(channelRequests(fetchSearch)).toEqual([
      '/api/search/channels?q=rank&offset=0', '/api/search/channels?q=rank&offset=20',
    ])
  })

  it('should replace only broadcasts when a load more response carries a different snapshot', async () => {
    for (const changedSnapshot of [8, null]) {
      const fetchSearch = setup([Response.json({ items: [offline], hasMore: false })], undefined, [
        broadcastPage(7, [firstLive], 'first'), broadcastPage(changedSnapshot, [newLive]),
      ])
      await screen.findByText('첫 방송')
      fireEvent.click(broadcastGroup().getByRole('button', { name: '더 보기' }))
      await screen.findByText('새 방송')
      expect(screen.queryByText('첫 방송')).toBeNull()
      expect(channelGroup().getByText('MyRank')).toBeTruthy()
      expect(channelRequests(fetchSearch)).toHaveLength(1)
      cleanup()
    }
    setup([Response.json({ items: [offline], hasMore: false })], undefined, [
      broadcastPage(null, [{ ...firstLive, viewerCount: undefined }], 'fallback'), broadcastPage(8, [newLive]),
    ])
    await screen.findByText('첫 방송')
    fireEvent.click(broadcastGroup().getByRole('button', { name: '더 보기' }))
    await screen.findByText('새 방송')
    expect(screen.queryByText('첫 방송')).toBeNull()
    expect(channelGroup().getByText('MyRank')).toBeTruthy()
  })

  it('should retain both result groups and retry only the same broadcast cursor when broadcast load more fails', async () => {
    const fetchSearch = setup([Response.json({ items: [offline], hasMore: false })], undefined, [
      broadcastPage(7, [firstLive], 'same'), new Response(null, { status: 503 }), broadcastPage(7, [lastLive]),
    ])
    await screen.findByText('첫 방송')
    fireEvent.click(broadcastGroup().getByRole('button', { name: '더 보기' }))
    const retry = await broadcastGroup().findByRole('button', { name: '재시도' })
    expect(broadcastGroup().getByText('첫 방송')).toBeTruthy()
    expect(channelGroup().getByText('MyRank')).toBeTruthy()
    fireEvent.click(retry)
    await screen.findByText('마지막 방송')
    expect(broadcastGroup().getByText('첫 방송')).toBeTruthy()
    expect(channelGroup().getByText('MyRank')).toBeTruthy()
    expect(broadcastRequests(fetchSearch)).toEqual([
      '/api/search/broadcasts?q=rank',
      '/api/search/broadcasts?q=rank&cursor=same',
      '/api/search/broadcasts?q=rank&cursor=same',
    ])
    expect(channelRequests(fetchSearch)).toHaveLength(1)
  })

  it('should reset both positions and ignore late old responses when a new query is submitted after loading both groups', async () => {
    const delayedChannel = pendingResponse()
    const delayedBroadcast = pendingResponse()
    const oldChannelMore = { ...offline, name: '이전 채널 더 보기' }
    const freshChannel = { ...offline, name: '새 채널' }
    const channelResponses = [
      Response.json({ items: twenty, hasMore: true }),
      Response.json({ items: [oldChannelMore], hasMore: true }),
    ]
    const fetchSearch = setup(channelResponses, undefined, [
      broadcastPage(7, [firstLive], 'one'),
      broadcastPage(7, [lastLive], 'two'),
      delayedBroadcast.promise,
      broadcastPage(8, [newLive]),
    ], delayedChannel.promise)
    await screen.findByText('첫 방송')
    fireEvent.click(broadcastGroup().getByRole('button', { name: '더 보기' }))
    fireEvent.click(channelGroup().getByRole('button', { name: '더 보기' }))
    await screen.findByText('마지막 방송')
    await screen.findByText('이전 채널 더 보기')
    fireEvent.click(broadcastGroup().getByRole('button', { name: '더 보기' }))
    fireEvent.click(channelGroup().getByRole('button', { name: '더 보기' }))
    expect(broadcastRequests(fetchSearch).at(-1)).toBe('/api/search/broadcasts?q=rank&cursor=two')
    expect(channelRequests(fetchSearch).at(-1)).toBe('/api/search/channels?q=rank&offset=21')

    channelResponses.push(Response.json({ items: [freshChannel], hasMore: false }))
    submit('fresh')
    await screen.findByText('새 채널')
    await screen.findByText('새 방송')
    expect(broadcastRequests(fetchSearch).at(-1)).toBe('/api/search/broadcasts?q=fresh')
    expect(channelRequests(fetchSearch).at(-1)).toBe('/api/search/channels?q=fresh&offset=0')
    await act(async () => {
      delayedChannel.resolve(Response.json({ items: [{ ...offline, name: '늦은 채널' }], hasMore: false }))
      delayedBroadcast.resolve(broadcastPage(7, [{ ...lastLive, title: '늦은 방송' }]))
    })
    expect(broadcastGroup().getAllByRole('heading', { level: 3 }).map((node) => node.textContent)).toEqual(['새 방송'])
    expect(channelGroup().getAllByRole('link').map((node) => node.textContent)).toEqual(['새 채널'])
  })

  it('should keep broadcast load more and omit its empty message when the current page has no details but has a next cursor', async () => {
    setup([], undefined, [broadcastPage(7, [], 'next'), broadcastPage(7, [lastLive])])
    await screen.findByRole('region', { name: '방송 중' })
    const more = await broadcastGroup().findByRole('button', { name: '더 보기' })
    expect(broadcastGroup().queryByText(/검색 결과가 없습니다/)).toBeNull()
    fireEvent.click(more)
    expect(await screen.findByText('마지막 방송')).toBeTruthy()
  })

  it('should show an empty message only for the exhausted group when it has no accumulated items', async () => {
    setup([Response.json({ items: [offline], hasMore: false })], undefined, [broadcastPage(7, [])])
    await screen.findByText('MyRank')
    expect(await broadcastGroup().findByText(/검색 결과가 없습니다/)).toBeTruthy()
    expect(channelGroup().queryByText(/검색 결과가 없습니다/)).toBeNull()
    cleanup()

    setup([], undefined, [broadcastPage(7, [firstLive])])
    await screen.findByText('첫 방송')
    expect(await channelGroup().findByText(/검색 결과가 없습니다/)).toBeTruthy()
    expect(broadcastGroup().queryByText(/검색 결과가 없습니다/)).toBeNull()
  })

  it('should retain earlier cards without showing an empty message when the final broadcast page has no items', async () => {
    const fetchSearch = setup([], undefined, [broadcastPage(7, [firstLive], 'next'), broadcastPage(7, [])])
    await screen.findByText('첫 방송')
    fireEvent.click(broadcastGroup().getByRole('button', { name: '더 보기' }))
    await screen.findByText('검색 결과가 없습니다.')
    expect(broadcastRequests(fetchSearch)).toHaveLength(2)
    const group = broadcastGroup()
    await waitFor(() => {
      expect(group.queryByRole('button', { name: '더 보기' })).toBeNull()
    })
    expect(group.getByText('첫 방송')).toBeTruthy()
    expect(group.queryByText(/검색 결과가 없습니다/)).toBeNull()
  })
})
