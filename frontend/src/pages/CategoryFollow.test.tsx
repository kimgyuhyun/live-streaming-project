import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchLiveCategories } from '../api/broadcasts.ts'
import { fetchFollowing } from '../api/follows.ts'
import CategoriesPage from './CategoriesPage.tsx'
import FollowingPage from './FollowingPage.tsx'

vi.mock('../api/broadcasts.ts', () => ({ fetchLiveCategories: vi.fn() }))
vi.mock('../api/community.ts', () => ({ fetchFollowingPosts: async () => ({ items: [] }) }))
vi.mock('../api/follows.ts', () => ({ fetchFollowing: vi.fn() }))

const names = Array.from({ length: 52 }, (_, index) => ({ id: index + 1, name: `항목${index + 1}` }))
const read = vi.fn<(signal: AbortSignal) => Promise<Response>>()
const change = vi.fn<(url: string, method: string, signal: AbortSignal) => Promise<Response>>()

function list(...ids: number[]) {
  return Response.json({ items: ids.map((id) => ({ ...names[id - 1], followedAt: '2026-06-01T01:00:00Z' })) })
}

function pending(signal: AbortSignal) {
  return new Promise<Response>((_, reject) => signal.addEventListener('abort', () => reject(signal.reason)))
}

function LocationText() {
  const location = useLocation()
  return <p>{location.pathname + location.search}</p>
}

function open(memberId: number | null = 1, page = '/categories', client = new QueryClient()) {
  client.setQueryData(['me'], memberId === null ? null : { id: memberId })
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[page]}>
        <Routes>
          <Route path="/categories" element={<CategoriesPage />} />
          <Route path="/following" element={<FollowingPage />} />
          <Route path="*" Component={LocationText} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return client
}

function button(name = '항목1 팔로우') {
  return screen.getByRole<HTMLButtonElement>('button', { name })
}

function advance(ms = 20) {
  return act(() => vi.advanceTimersByTimeAsync(ms))
}

async function click(name?: string) {
  fireEvent.click(button(name))
  await advance()
}

beforeEach(() => {
  vi.useFakeTimers()
  vi.mocked(fetchLiveCategories).mockReset().mockResolvedValue([])
  vi.mocked(fetchFollowing).mockReset().mockResolvedValue({ items: [], hasMore: false })
  read.mockReset().mockImplementation(async () => list())
  change.mockReset().mockImplementation(async () => new Response(null, { status: 204 }))
  vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
    if (url === '/api/categories') return Response.json(names)
    if (url === '/api/me/following/categories') return read(init.signal!)
    return change(url, init.method!, init.signal!)
  })
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

describe('CategoriesPage', () => {
  it('should retain the first category failure and retry notice when the second save starts a deferred list read, the first save is rejected and the read then resolves with only the second category', async () => {
    let rejectFirst!: (response: Response) => void
    let finishRead!: (response: Response) => void
    change.mockImplementationOnce(() => new Promise((resolve) => { rejectFirst = resolve }))
    read.mockResolvedValueOnce(list()).mockImplementationOnce(() => new Promise((resolve) => { finishRead = resolve }))
    open()
    await advance()
    await click()
    expect(button().disabled).toBe(true)
    await click('항목2 팔로우')
    expect(read).toHaveBeenCalledTimes(2)
    expect(button('항목2 팔로우 취소').disabled).toBe(true)
    rejectFirst(new Response(null, { status: 404 }))
    await advance()
    expect(screen.getByRole('alert').textContent).toContain('다시')
    finishRead(list(2))
    await advance()
    expect(button('항목2 팔로우 취소').disabled).toBe(false)
    expect(button().disabled).toBe(false)
    expect(screen.getByRole('alert').textContent).toContain('다시')
  })

  it('should follow only by button and navigate by name when numbers fail for 52 categories', async () => {
    vi.mocked(fetchLiveCategories).mockRejectedValue(new Error())
    read.mockResolvedValueOnce(list()).mockResolvedValueOnce(list(1))
    open()
    await advance()
    expect(screen.getAllByRole('button', { name: /팔로우$/ })).toHaveLength(52)
    await click()
    expect(change).toHaveBeenCalledWith('/api/categories/1/follow', 'PUT', expect.any(AbortSignal))
    await click('항목1 팔로우 취소')
    expect(change).toHaveBeenLastCalledWith('/api/categories/1/follow', 'DELETE', expect.any(AbortSignal))
    expect(button().disabled).toBe(false)
    fireEvent.click(screen.getByRole('link', { name: '항목1' }))
    expect(screen.getByText('/lives?categoryId=1')).toBeDefined()
    expect(change).toHaveBeenCalledTimes(2)
  })

  it('should send guests to login without saving when they press follow', async () => {
    open(null)
    await advance()
    await click()
    expect(screen.getByText('/login')).toBeDefined()
    expect(change).not.toHaveBeenCalled()
    expect(read).not.toHaveBeenCalled()
  })

  it('should keep the newest choices and lock only pending buttons when older reads finish late', async () => {
    let finish!: (response: Response) => void
    read.mockResolvedValueOnce(list()).mockImplementationOnce(() => new Promise((resolve) => { finish = resolve }))
      .mockResolvedValueOnce(list(2, 1))
    open()
    await advance()
    await click()
    expect(button('항목1 팔로우 취소').disabled).toBe(true)
    expect(button('항목2 팔로우').disabled).toBe(false)
    await click('항목2 팔로우')
    expect(read.mock.calls[1][0].aborted).toBe(true)
    finish(list(1))
    await advance()
    expect(button('항목2 팔로우 취소').disabled).toBe(false)
    expect(button('항목1 팔로우 취소').disabled).toBe(false)
  })

  it('should hide old choices when accounts change during a request', async () => {
    let finish!: (response: Response) => void
    read.mockResolvedValueOnce(list(1)).mockResolvedValueOnce(list(2))
    change.mockImplementationOnce(() => new Promise((resolve) => { finish = resolve }))
    const client = open()
    await advance()
    await click('항목1 팔로우 취소')
    expect(button('항목1 팔로우 취소').disabled).toBe(true)
    client.setQueryData(['me'], { id: 2 })
    await advance()
    expect(button('항목2 팔로우 취소').disabled).toBe(false)
    finish(new Response(null, { status: 204 }))
    await advance()
    expect(button().disabled).toBe(false)
    expect(button('항목2 팔로우 취소').disabled).toBe(false)
  })

  it('should end the list wait at 5000 ms but not 4999 and allow retry when names are public', async () => {
    read.mockImplementationOnce(pending).mockResolvedValueOnce(list(1))
    open()
    await advance(4999)
    expect(read).toHaveBeenCalledTimes(1)
    expect(read.mock.calls[0][0].aborted).toBe(false)
    expect(screen.getByRole('link', { name: '항목1' }).getAttribute('href')).toBe('/lives?categoryId=1')
    expect(within(screen.getAllByRole('listitem')[0]).getByRole<HTMLButtonElement>('button').disabled).toBe(true)
    await advance(1)
    expect(read.mock.calls[0][0].aborted).toBe(true)
    await advance()
    expect(screen.getAllByRole('link')).toHaveLength(52)
    await click('팔로우 목록 다시 시도')
    expect(button('항목1 팔로우 취소').disabled).toBe(false)
  })

  it('should read once at 5000 ms but not 4999 and lock the last value until retry when the change times out', async () => {
    change.mockImplementationOnce((_, __, signal) => pending(signal))
    read.mockResolvedValueOnce(list()).mockRejectedValueOnce(new Error()).mockResolvedValueOnce(list(1))
    open()
    await advance()
    fireEvent.click(button())
    await advance(4999)
    expect(change.mock.calls[0][2].aborted).toBe(false)
    expect(read).toHaveBeenCalledTimes(1)
    await advance(1)
    expect(change.mock.calls[0][2].aborted).toBe(true)
    await advance()
    expect(read).toHaveBeenCalledTimes(2)
    expect(button().disabled).toBe(true)
    expect(button('항목2 팔로우').disabled).toBe(false)
    expect(screen.getByRole('alert').textContent).toContain('확인')
    await click('팔로우 목록 다시 시도')
    expect(button('항목1 팔로우 취소').disabled).toBe(false)
    expect(change).toHaveBeenCalledTimes(1)
  })

  it('should keep the new value locked until list retry when confirmation fails after 204', async () => {
    read.mockResolvedValueOnce(list()).mockRejectedValueOnce(new Error()).mockResolvedValueOnce(list(1))
    open()
    await advance()
    await click()
    expect(button('항목1 팔로우 취소').disabled).toBe(true)
    expect(button('항목2 팔로우').disabled).toBe(false)
    await click('팔로우 목록 다시 시도')
    expect(button('항목1 팔로우 취소').disabled).toBe(false)
    expect(change).toHaveBeenCalledTimes(1)
    expect(read).toHaveBeenCalledTimes(3)
  })

  it('should keep the last selection and allow retry when a change is rejected', async () => {
    change.mockResolvedValueOnce(new Response(null, { status: 404 }))
    read.mockResolvedValueOnce(list(1)).mockResolvedValueOnce(list())
    open()
    await advance()
    await click('항목1 팔로우 취소')
    expect(button('항목1 팔로우 취소').disabled).toBe(false)
    expect(screen.getByRole('alert').textContent).toContain('다시')
    await click('항목1 팔로우 취소')
    expect(button().disabled).toBe(false)
    expect(screen.queryByRole('alert')).toBeNull()
  })
})

describe('FollowingPage', () => {
  it('should keep the empty category link and omit the rejected category when an empty list is cached, a follow is rejected and the next read fails after opening the following tab', async () => {
    read.mockResolvedValueOnce(list()).mockRejectedValueOnce(new Error())
    change.mockResolvedValueOnce(new Response(null, { status: 404 }))
    const client = open()
    await advance()
    await click()
    expect(screen.getByRole('alert').textContent).toContain('다시')
    cleanup()
    open(1, '/following', client)
    await advance()
    await click('카테고리')
    expect(read).toHaveBeenCalledTimes(2)
    expect(button('팔로우 목록 다시 시도')).toBeDefined()
    expect(screen.queryByRole('link', { name: '항목1' })).toBeNull()
    expect(screen.getByRole('link', { name: '카테고리 목록 보기' }).getAttribute('href')).toBe('/categories')
  })

  it('should share cancellation and the empty link without counts when no channel is followed', async () => {
    read.mockResolvedValueOnce(list(1)).mockResolvedValueOnce(list())
    open(1, '/following')
    await advance()
    expect(screen.getByText('팔로우한 채널이 없습니다.')).toBeDefined()
    await click('카테고리')
    expect(screen.getByRole('link', { name: '항목1' }).getAttribute('href')).toBe('/lives?categoryId=1')
    await click('항목1 팔로우 취소')
    expect(change).toHaveBeenCalledWith('/api/categories/1/follow', 'DELETE', expect.any(AbortSignal))
    expect(screen.getByRole('link').getAttribute('href')).toBe('/categories')
    expect(fetchLiveCategories).not.toHaveBeenCalled()
    read.mockImplementationOnce(pending)
    fireEvent.click(screen.getByRole('link'))
    await advance()
    expect(button().disabled).toBe(false)
  })

  it('should show category links and cancel without counts when channels fail', async () => {
    vi.mocked(fetchFollowing).mockRejectedValue(new Error())
    read.mockResolvedValueOnce(list(2, 1))
    open(1, '/following')
    await advance()
    await click('카테고리')
    expect(screen.getAllByRole('link').map((link) => link.getAttribute('href')))
      .toEqual(['/lives?categoryId=2', '/lives?categoryId=1'])
    expect(button('항목2 팔로우 취소').disabled).toBe(false)
    expect(fetchLiveCategories).not.toHaveBeenCalled()
  })
})
