import { focusManager, onlineManager, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { createMemoryRouter, Outlet, RouterProvider } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchBroadcasts, fetchLiveCategories, type LiveCategory } from '../api/broadcasts.ts'
import { ApiError } from '../api/client.ts'
import { fetchMe } from '../api/members.ts'
import HomePage from '../pages/HomePage.tsx'
import Sidebar from './Sidebar.tsx'

vi.mock('../api/broadcasts.ts', () => ({ fetchBroadcasts: vi.fn(), fetchLiveCategories: vi.fn() }))
vi.mock('../api/members.ts', () => ({ fetchMe: vi.fn() }))

const fetchLiveCategoriesMock = vi.mocked(fetchLiveCategories)

const FAILED = '카테고리 숫자를 불러오지 못했습니다'
const EMPTY = '지금 방송 중인 카테고리가 없습니다'

const BEFORE: LiveCategory[] = [{ categoryId: 44, name: '음악', viewerCount: 7, liveCount: 2 }]
const AFTER: LiveCategory[] = [{ categoryId: 50, name: '공부', viewerCount: 1234, liveCount: 3 }]

// 메인과 사이드바를 실제 화면처럼 함께 띄운다. 재시도·갱신 기본값도 앱과 같은 QueryClient를 쓴다
function renderHome() {
  const router = createMemoryRouter([
    {
      element: (
        <>
          <Sidebar collapsed={false} open={false} onClose={() => {}} />
          <Outlet />
        </>
      ),
      children: [
        { index: true, element: <HomePage /> },
        { path: 'categories', element: <p>카테고리 화면</p> },
      ],
    },
  ])
  render(
    <QueryClientProvider client={new QueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return router
}

function home(): HTMLElement {
  return screen.getByRole('region', { name: '이런 카테고리는 어때요?' })
}

function sidebar(): HTMLElement {
  return screen.getByRole('region', { name: '인기 카테고리' })
}

function sections(): HTMLElement[] {
  return [home(), sidebar()]
}

// 두 칸의 카테고리 줄 글자
function rows(): (string | null)[][] {
  return sections().map((section) => within(section).queryAllByRole('listitem').map((row) => row.textContent))
}

const BEFORE_ROWS = [['7명음악라이브 2개'], ['음악2개 방송7']]
const AFTER_ROWS = [['1,234명공부라이브 3개'], ['공부3개 방송1,234']]

// 두 칸에 안내가 보이나
function notices(): boolean[] {
  return sections().map((section) => within(section).queryByText(FAILED) !== null)
}

function retryButtons(): HTMLButtonElement[] {
  return sections().map((section) => within(section).getByRole<HTMLButtonElement>('button', { name: '다시 시도' }))
}

function refreshButton(): HTMLButtonElement {
  return screen.getByRole<HTMLButtonElement>('button', { name: '인기 카테고리 새로고침' })
}

// 손으로 끝내는 응답
function pending() {
  let respond!: (categories: LiveCategory[]) => void
  fetchLiveCategoriesMock.mockReturnValueOnce(
    new Promise((resolve) => {
      respond = resolve
    }),
  )
  return respond
}

// ms 뒤에 답한다. 진짜 fetch처럼 신호가 끊기면 실패한다
function respondAfter(ms: number) {
  fetchLiveCategoriesMock.mockImplementation(
    (signal) =>
      new Promise((resolve, reject) => {
        signal?.addEventListener('abort', () => reject(signal.reason))
        setTimeout(() => resolve(BEFORE), ms)
      }),
  )
}

function advance(ms: number) {
  return act(() => vi.advanceTimersByTimeAsync(ms))
}

beforeEach(() => {
  vi.mocked(fetchMe).mockReset().mockRejectedValue(new ApiError(401, null))
  vi.mocked(fetchBroadcasts)
    .mockReset()
    .mockResolvedValue({
      snapshot: 7,
      items: [
        {
          broadcastId: 1,
          channelId: 101,
          channelName: '채널1',
          title: '인기 방송',
          viewerCount: 10,
          startedAt: '2026-12-23T10:00:00',
          category: null,
          tags: [],
          profileImage: null,
          previewImage: null,
        },
      ],
      hasMore: false,
    })
  fetchLiveCategoriesMock.mockReset().mockResolvedValue(BEFORE)
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  focusManager.setFocused(undefined)
  onlineManager.setOnline(true)
})

describe('useLiveCategories', () => {
  it('should request once when the home page and the sidebar open together', async () => {
    renderHome()

    await waitFor(() => expect(rows()).toEqual(BEFORE_ROWS))
    expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(1)
  })

  it('should request once more and update both sections when the sidebar refresh button is clicked', async () => {
    renderHome()
    await waitFor(() => expect(rows()).toEqual(BEFORE_ROWS))
    fetchLiveCategoriesMock.mockResolvedValue(AFTER)

    fireEvent.click(refreshButton())

    await waitFor(() => expect(rows()).toEqual(AFTER_ROWS))
    expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(2)
  })

  it('should request again when the home page is opened again while the sidebar stays', async () => {
    const router = renderHome()
    await waitFor(() => expect(rows()).toEqual(BEFORE_ROWS))
    fetchLiveCategoriesMock.mockResolvedValue(AFTER)

    await act(() => router.navigate('/categories'))
    expect(screen.getByText('카테고리 화면')).not.toBeNull()
    expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(1)
    await act(() => router.navigate('/'))

    await waitFor(() => expect(rows()).toEqual(AFTER_ROWS))
    expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(2)
  })

  it('should remove the failure notice from both sections when a retry succeeds', async () => {
    fetchLiveCategoriesMock.mockRejectedValueOnce(new ApiError(503, null))
    renderHome()
    await waitFor(() => expect(notices()).toEqual([true, true]))

    fireEvent.click(retryButtons()[0])

    await waitFor(() => expect(rows()).toEqual(BEFORE_ROWS))
    expect(notices()).toEqual([false, false])
  })

  it('should show 지금 방송 중인 카테고리가 없습니다 in both sections when no category is live', async () => {
    fetchLiveCategoriesMock.mockResolvedValue([])
    renderHome()

    expect(await within(home()).findByText(EMPTY)).not.toBeNull()
    expect(within(sidebar()).queryByText(EMPTY)).not.toBeNull()
  })

  it('should not request when the window gets focus again', async () => {
    renderHome()
    await waitFor(() => expect(rows()).toEqual(BEFORE_ROWS))

    await act(async () => {
      focusManager.setFocused(false)
      focusManager.setFocused(true)
    })

    expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(1)
  })

  it('should not request when the network reconnects', async () => {
    renderHome()
    await waitFor(() => expect(rows()).toEqual(BEFORE_ROWS))

    await act(async () => {
      onlineManager.setOnline(false)
      onlineManager.setOnline(true)
    })

    expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(1)
  })

  it('should send no extra request when refresh is clicked again while one is in flight', async () => {
    renderHome()
    await waitFor(() => expect(rows()).toEqual(BEFORE_ROWS))
    const respond = pending()

    fireEvent.click(refreshButton())
    fireEvent.click(refreshButton())
    await act(async () => respond(AFTER))

    await waitFor(() => expect(rows()).toEqual(AFTER_ROWS))
    expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(2)
  })

  it('should show the categories when the response arrives at 2,999 ms', async () => {
    vi.useFakeTimers()
    respondAfter(2_999)
    renderHome()

    await advance(3_100)

    expect(rows()).toEqual(BEFORE_ROWS)
    expect(notices()).toEqual([false, false])
  })

  it('should show the failure notice when there is no response at 3,000 ms', async () => {
    vi.useFakeTimers()
    respondAfter(60_000)
    renderHome()

    await advance(2_999)
    expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(1)
    expect(notices()).toEqual([false, false])
    await advance(10)

    expect(notices()).toEqual([true, true])
  })

  it('should show the notice with 다시 시도 in both sections and keep 인기 LIVE when the request fails with 503', async () => {
    fetchLiveCategoriesMock.mockRejectedValue(new ApiError(503, null))
    renderHome()

    await waitFor(() => expect(notices()).toEqual([true, true]))
    expect(retryButtons().map((button) => button.disabled)).toEqual([false, false])
    expect(within(screen.getByRole('region', { name: '인기 LIVE' })).queryByText('인기 방송')).not.toBeNull()
  })

  it('should not retry by itself when the request fails', async () => {
    vi.useFakeTimers()
    fetchLiveCategoriesMock.mockRejectedValue(new ApiError(503, null))
    renderHome()

    await advance(60_000)

    expect(notices()).toEqual([true, true])
    expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(1)
  })

  it('should keep the previous numbers and add the notice when a refresh fails', async () => {
    renderHome()
    await waitFor(() => expect(rows()).toEqual(BEFORE_ROWS))
    fetchLiveCategoriesMock.mockRejectedValue(new ApiError(503, null))

    fireEvent.click(refreshButton())

    await waitFor(() => expect(notices()).toEqual([true, true]))
    expect(rows()).toEqual(BEFORE_ROWS)
  })

  it('should keep the notice and disable only 다시 시도 while retrying when nothing was received before', async () => {
    fetchLiveCategoriesMock.mockRejectedValueOnce(new ApiError(503, null))
    renderHome()
    await waitFor(() => expect(notices()).toEqual([true, true]))
    pending()

    fireEvent.click(retryButtons()[0])

    await waitFor(() => expect(retryButtons().map((button) => button.disabled)).toEqual([true, true]))
    expect(notices()).toEqual([true, true])
    expect(refreshButton().disabled).toBe(false)
  })

  it('should keep the numbers and the notice and disable only 다시 시도 while retrying when numbers were received before', async () => {
    renderHome()
    await waitFor(() => expect(rows()).toEqual(BEFORE_ROWS))
    fetchLiveCategoriesMock.mockRejectedValueOnce(new ApiError(503, null))
    fireEvent.click(refreshButton())
    await waitFor(() => expect(notices()).toEqual([true, true]))
    pending()

    fireEvent.click(retryButtons()[1])

    await waitFor(() => expect(retryButtons().map((button) => button.disabled)).toEqual([true, true]))
    expect(notices()).toEqual([true, true])
    expect(rows()).toEqual(BEFORE_ROWS)
    expect(refreshButton().disabled).toBe(false)
  })

  it('should show the failure notice instead of waiting for a connection when the browser is offline', async () => {
    onlineManager.setOnline(false)
    fetchLiveCategoriesMock.mockRejectedValue(new TypeError('Failed to fetch'))
    renderHome()

    await waitFor(() => expect(notices()).toEqual([true, true]))
    expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(1)
  })
})
