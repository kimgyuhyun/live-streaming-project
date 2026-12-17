import { onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import Header from '../components/Header.tsx'
import SearchPage from './SearchPage.tsx'

vi.mock('../api/members.ts', () => ({ fetchMe: vi.fn(async () => { throw new Error('401') }) }))

const offline = { channelId: 42, name: 'MyRank', followerCount: 17, live: false }
const twenty = Array.from({ length: 20 }, (_, index) => ({
  channelId: index + 1, name: `채널 ${index + 1}`, followerCount: 20 - index, live: false,
}))

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

function Location() {
  const { pathname, search } = useLocation()
  return <output data-testid="location">{pathname + search}</output>
}

function setup(responses: Response[] = [], entry = '/search?q=rank') {
  const fetchSearch = vi.fn<(_url: string) => Promise<Response>>()
  for (const response of responses) {
    fetchSearch.mockResolvedValueOnce(response)
  }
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

function submit(q: string) {
  fireEvent.change(screen.getByRole('searchbox'), { target: { value: q } })
  fireEvent.click(screen.getByRole('button', { name: '검색', exact: true }))
}

describe('SearchPage', () => {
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
    expect(fetchSearch.mock.calls.map(([url]) => url)).toEqual([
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
    expect(fetchSearch.mock.calls.map(([url]) => url)).toEqual([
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
    expect(fetchSearch.mock.calls[2]?.[0]).toBe('/api/search/channels?q=missing&offset=0')
  })

  it('should show guidance without fetching for an invalid direct URL', () => {
    for (const entry of ['/search', '/search?q=++', '/search?q=a', `/search?q=${'x'.repeat(31)}`]) {
      const fetchSearch = setup([], entry)
      expect(screen.getByRole('alert').textContent).toContain('2~30자')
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
    expect(fetchSearch.mock.calls.map(([url]) => url)).toEqual([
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
    expect(fetchSearch.mock.calls.map(([url]) => url)).toEqual([
      '/api/search/channels?q=rank&offset=0',
      '/api/search/channels?q=rank&offset=20',
      '/api/search/channels?q=rank&offset=20',
    ])
  })
})
