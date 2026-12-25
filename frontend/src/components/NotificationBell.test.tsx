import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client.ts'
import { fetchMe } from '../api/members.ts'
import { fetchNotifications, fetchUnreadNotifications, markNotificationsRead } from '../api/notifications.ts'
import { FakeEventSource } from './fakeEventSource.ts'
import Header from './Header.tsx'
import StudioHeader from './StudioHeader.tsx'
import NotificationBell from './NotificationBell.tsx'

vi.mock('../api/notifications.ts')
vi.mock('../api/members.ts')

const list = vi.mocked(fetchNotifications)
const unread = vi.mocked(fetchUnreadNotifications)
const mark = vi.mocked(markNotificationsRead)
const readAt = '2026-12-24T03:04:05Z'
const ids = (count: number) => Array.from({ length: count }, (_, i) => count - i)

function page(numbers: number[], unreadBroadcastIds = numbers, hasMore = false, read: string | null = null) {
  return {
    items: numbers.map(broadcastId => ({
      broadcastId, channelId: 77, channelName: '하늘', title: '방송 ' + broadcastId,
      startedAt: '2026-12-24T01:23:00Z', readAt: read,
    })),
    hasMore, unreadBroadcastIds,
  }
}

function show(child: React.ReactNode = <NotificationBell memberId={1} />, path = '/') {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[path]}>{child}</MemoryRouter></QueryClientProvider>)
}

// 연결이 열려 첫 숫자를 읽을 때까지 기다린다
async function connected() {
  await waitFor(() => expect(FakeEventSource.latest()?.readyState).toBe(FakeEventSource.OPEN))
  await waitFor(() => expect(unread).toHaveBeenCalled())
}

function receive(broadcastId: number) {
  act(() => FakeEventSource.latest().receive({
    broadcastId, channelId: 77, channelName: '하늘', title: '방송 ' + broadcastId, startedAt: '2026-12-24T01:23:00Z',
  }))
}

function badge() {
  return screen.getByRole('button', { name: '알림' }).textContent
}

function setTab(state: 'visible' | 'hidden') {
  vi.spyOn(document, 'visibilityState', 'get').mockReturnValue(state)
  fireEvent(document, new Event('visibilitychange'))
}

async function open() {
  fireEvent.click(await screen.findByRole('button', { name: '알림' }))
}

beforeEach(() => {
  vi.resetAllMocks()
  vi.stubGlobal('EventSource', FakeEventSource)
  FakeEventSource.reset()
  vi.mocked(fetchMe).mockResolvedValue({ id: 1, nickname: '나', email: 'a@test.com', role: 'STREAMER', profileImage: null })
  unread.mockResolvedValue({ broadcastIds: [] })
  list.mockResolvedValue(page([]))
  mark.mockResolvedValue({ readAt })
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

describe('NotificationBell', () => {
  it('should highlight item twenty one on the next page when a deferred mark returns null after another tab marks all twenty one IDs from the first snapshot', async () => {
    let finish!: (value: { readAt: null }) => void
    mark.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    list.mockResolvedValueOnce(page(ids(21).slice(0, 20), ids(21), true))
      .mockResolvedValueOnce(page([1], [], false, readAt))
    show()
    await open()
    await waitFor(() => expect(mark).toHaveBeenCalledWith(ids(21)))
    expect(screen.getAllByText('새 알림')).toHaveLength(20)
    await act(async () => finish({ readAt: null }))
    fireEvent.click(await screen.findByRole('button', { name: '더 보기' }))
    await screen.findByText('방송 1')
    expect(list).toHaveBeenLastCalledWith(2)
    expect(screen.getAllByText('새 알림')).toHaveLength(21)
  })

  it('should keep the new unread badge when a deferred empty first page resolves after a tab return lookup reports one new ID', async () => {
    let finish!: (value: ReturnType<typeof page>) => void
    list.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    unread.mockResolvedValueOnce({ broadcastIds: [] }).mockResolvedValue({ broadcastIds: [7] })
    show()
    await open()
    expect(list).toHaveBeenCalledTimes(1)
    const visibility = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden')
    fireEvent(document, new Event('visibilitychange'))
    visibility.mockReturnValue('visible')
    fireEvent(document, new Event('visibilitychange'))
    await screen.findByText('1')
    expect(unread).toHaveBeenCalledTimes(2)
    await act(async () => finish(page([])))
    await screen.findByText('받은 알림이 없습니다')
    expect(screen.getByRole('button', { name: '알림' }).textContent).toBe('1')
  })

  it('should show channel names titles and start times and link to the channel when an ended broadcast is selected', async () => {
    list.mockResolvedValue(page([42]))
    show()
    await open()
    const link = await screen.findByRole('link', { name: /방송 42/ })
    expect(link.textContent).toContain('하늘')
    expect(link.getAttribute('href')).toBe('/channels/77')
    const time = link.querySelector('time')
    expect(time?.dateTime).toBe('2026-12-24T01:23:00Z')
    expect(time?.textContent).toMatch(/\d+:23/)
  })

  it('should clear the badge and highlight three new items only until closed when the inbox opens', async () => {
    unread.mockResolvedValueOnce({ broadcastIds: ids(3) })
    list.mockResolvedValueOnce(page(ids(3))).mockResolvedValue(page(ids(3), [], false, readAt))
    show()
    await screen.findByText('3')
    await open()
    expect(await screen.findAllByText('새 알림')).toHaveLength(3)
    await waitFor(() => expect(mark).toHaveBeenCalledWith([3, 2, 1]))
    await waitFor(() => expect(screen.queryByText('3')).toBeNull())
    await open()
    expect(screen.queryByText('방송 3')).toBeNull()
    await open()
    await screen.findByText('방송 3')
    expect(screen.queryByText('새 알림')).toBeNull()
    expect(screen.queryByText('3')).toBeNull()
  })

  it('should highlight the next page too when all 21 new items are marked on opening', async () => {
    list.mockResolvedValueOnce(page(ids(21).slice(0, 20), ids(21), true))
      .mockResolvedValue(page([1], [], false, readAt))
    show()
    await open()
    await waitFor(() => expect(mark).toHaveBeenCalledWith(ids(21)))
    fireEvent.click(await screen.findByRole('button', { name: '더 보기' }))
    await screen.findByText('방송 1')
    expect(list).toHaveBeenLastCalledWith(2)
    expect(screen.getAllByText('새 알림')).toHaveLength(21)
  })

  it('should refresh only on mount and tab return when the header stays mounted', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    unread.mockResolvedValueOnce({ broadcastIds: [1] }).mockResolvedValue({ broadcastIds: [2, 1] })
    show()
    await screen.findByText('1')
    await act(() => vi.advanceTimersByTimeAsync(120000))
    const visibility = vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden')
    fireEvent(document, new Event('visibilitychange'))
    expect(unread).toHaveBeenCalledTimes(1)
    visibility.mockReturnValue('visible')
    fireEvent(document, new Event('visibilitychange'))
    await screen.findByText('2')
    expect(unread).toHaveBeenCalledTimes(2)
  })

  it('should show 받은 알림이 없습니다 without marking when the inbox is empty', async () => {
    show()
    await open()
    await screen.findByText('받은 알림이 없습니다')
    expect(mark).not.toHaveBeenCalled()
  })

  it('should show the remaining count when a delayed delivery arrives before marking', async () => {
    unread.mockResolvedValueOnce({ broadcastIds: [102, 100] }).mockResolvedValue({ broadcastIds: [101] })
    list.mockResolvedValue(page([102, 100]))
    show()
    await screen.findByText('2')
    await open()
    await screen.findByText('1')
    expect(mark).toHaveBeenCalledWith([102, 100])
  })

  it('should skip marking when the first page contains only previously read items and the unread set is empty', async () => {
    list.mockResolvedValue(page([7], [], false, readAt))
    show()
    await open()
    await screen.findByText('방송 7')
    expect(mark).not.toHaveBeenCalled()
  })

  it('should keep the count and offer 다시 시도 without marking when the first page fails', async () => {
    unread.mockResolvedValue({ broadcastIds: [5] })
    list.mockRejectedValueOnce(new Error()).mockResolvedValue(page([5]))
    show()
    await screen.findByText('1')
    await open()
    await screen.findByText('알림을 불러오지 못했습니다')
    expect(screen.getByText('1')).toBeTruthy()
    expect(mark).not.toHaveBeenCalled()
    fireEvent.click(screen.getByRole('button', { name: '다시 시도' }))
    await screen.findByText('방송 5')
  })

  it('should keep earlier items and retry the same page when loading more fails', async () => {
    list.mockResolvedValueOnce(page([5], [5], true)).mockRejectedValueOnce(new Error()).mockResolvedValue(page([4]))
    show()
    await open()
    fireEvent.click(await screen.findByRole('button', { name: '더 보기' }))
    const retry = await screen.findByRole('button', { name: '다시 시도' })
    expect(screen.getByText('방송 5')).toBeTruthy()
    fireEvent.click(retry)
    await screen.findByText('방송 4')
    expect(list.mock.calls.slice(1)).toEqual([[5], [5]])
    expect(screen.getByText('방송 5')).toBeTruthy()
  })

  it('should silently restore the badge from the server when marking fails', async () => {
    unread.mockResolvedValueOnce({ broadcastIds: [1] }).mockResolvedValue({ broadcastIds: [2, 1] })
    list.mockResolvedValue(page([1]))
    mark.mockRejectedValue(new Error())
    show()
    await screen.findByText('1')
    await open()
    await screen.findByText('2')
    expect(mark).toHaveBeenCalledWith([1])
    expect(screen.getByText('방송 1')).toBeTruthy()
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('should hide only the badge when unread lookup fails', async () => {
    unread.mockRejectedValue(new Error())
    show()
    await open()
    await screen.findByText('받은 알림이 없습니다')
    expect(unread).toHaveBeenCalled()
    expect(screen.getByRole('button', { name: '알림' }).textContent).not.toMatch(/\d/)
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('should discard previous inbox results when the signed in member changes', async () => {
    let release!: (value: ReturnType<typeof page>) => void
    list.mockReturnValueOnce(new Promise(resolve => { release = resolve })).mockResolvedValue(page([6]))
    const client = new QueryClient()
    const bell = (memberId: number) => (
      <QueryClientProvider client={client}>
        <MemoryRouter><NotificationBell memberId={memberId} /></MemoryRouter>
      </QueryClientProvider>
    )
    const view = render(bell(1))
    await open()
    await waitFor(() => expect(list).toHaveBeenCalledTimes(1))
    view.rerender(bell(2))
    await open()
    await screen.findByText('방송 6')
    await act(async () => release(page([7])))
    expect(screen.queryByText('방송 7')).toBeNull()
    expect(mark.mock.calls).toEqual([[[6]]])
  })

  it('should raise the count by one and show the channel name and title linking to the channel when a notification arrives', async () => {
    unread.mockResolvedValue({ broadcastIds: [5] })
    show()
    await connected()
    await screen.findByText('1')

    receive(8)

    expect(badge()).toBe('2')
    const link = within(screen.getByRole('status')).getByRole('link')
    expect(link.textContent).toContain('하늘')
    expect(link.textContent).toContain('방송 8')
    expect(link.getAttribute('href')).toBe('/channels/77')
    expect(unread).toHaveBeenCalledTimes(1)
  })

  it('should replace the notice and count both when another notification arrives while one is shown', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    show()
    await connected()
    receive(8)
    await act(() => vi.advanceTimersByTimeAsync(3000))

    receive(9)
    // 앞 안내의 남은 시간이 아니라 새것의 5초를 센다
    await act(() => vi.advanceTimersByTimeAsync(4000))

    expect(screen.getByRole('status').textContent).toContain('방송 9')
    expect(screen.getByRole('status').textContent).not.toContain('방송 8')
    expect(badge()).toBe('2')
  })

  it('should put the item on top and mark it read without a notice when a notification arrives while the inbox is open', async () => {
    list.mockResolvedValue(page([5], [], false, readAt))
    show()
    await connected()
    await open()
    await screen.findByText('방송 5')

    receive(4)

    await waitFor(() => expect(mark.mock.calls).toEqual([[[4]]]))
    expect(screen.getAllByRole('link').map(link => link.querySelector('span:last-of-type')?.textContent))
      .toEqual(['방송 4', '방송 5'])
    expect(screen.getAllByText('새 알림')).toHaveLength(1)
    expect(screen.queryByRole('status')).toBeNull()
    await waitFor(() => expect(badge()).toBe(''))
  })

  it('should keep the notice at 4999 milliseconds and remove it at 5000 milliseconds when nothing else arrives', async () => {
    show()
    await connected()
    vi.useFakeTimers()
    receive(8)

    await act(() => vi.advanceTimersByTimeAsync(4999))
    expect(screen.getByRole('status').textContent).toContain('방송 8')
    await act(() => vi.advanceTimersByTimeAsync(1))

    expect(screen.queryByRole('status')).toBeNull()
    expect(badge()).toBe('1')
  })

  it('should raise only the count when the member is viewing that channel page', async () => {
    show(undefined, '/channels/77')
    await connected()

    receive(8)

    expect(badge()).toBe('1')
    expect(screen.queryByRole('status')).toBeNull()
  })

  it('should count once when the same notification was already in the unread lookup before it arrived on the stream', async () => {
    unread.mockResolvedValue({ broadcastIds: [8] })
    show()
    await connected()
    await screen.findByText('1')

    receive(8)

    expect(screen.getByRole('status').textContent).toContain('방송 8')
    expect(badge()).toBe('1')
  })

  it('should count a notification that arrives during an unread lookup whose response does not contain it', async () => {
    let finish!: (value: { broadcastIds: number[] }) => void
    unread.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    show()
    await connected()
    receive(8)
    expect(badge()).toBe('1')

    await act(async () => finish({ broadcastIds: [5] }))

    expect(badge()).toBe('2')
  })

  it('should ignore a late notification when the inbox already listed it as read', async () => {
    list.mockResolvedValue(page([8]))
    show()
    await connected()
    await open()
    await waitFor(() => expect(mark).toHaveBeenCalledWith([8]))
    await waitFor(() => expect(unread).toHaveBeenCalledTimes(2))
    await open()

    receive(8)
    expect(badge()).toBe('')
    expect(screen.queryByRole('status')).toBeNull()

    // 연결은 살아 있어 다음 알림은 센다
    receive(9)
    expect(badge()).toBe('1')
  })

  it('should correct the count without showing a past notice when the tab becomes visible again', async () => {
    show()
    await connected()
    receive(8)
    expect(screen.getByRole('status')).toBeTruthy()
    unread.mockResolvedValue({ broadcastIds: [10, 9, 8] })

    setTab('hidden')
    setTab('visible')

    await screen.findByText('3')
    expect(screen.queryByRole('status')).toBeNull()
  })

  it('should load and mark the whole first page when a notification arrives after the first page failed', async () => {
    list.mockRejectedValueOnce(new Error()).mockResolvedValue(page([10, 9, 5], [9, 5]))
    show()
    await connected()
    await open()
    await screen.findByText('알림을 불러오지 못했습니다')
    receive(10)
    await screen.findByText('방송 10')

    fireEvent.click(screen.getByRole('button', { name: '다시 시도' }))

    await screen.findByText('방송 5')
    expect(list).toHaveBeenLastCalledWith(undefined)
    await waitFor(() => expect(mark.mock.calls).toEqual([[[10]], [[9, 5]]]))
    expect(screen.getAllByText(/^방송 \d+$/).map(title => title.textContent)).toEqual(['방송 10', '방송 9', '방송 5'])
  })

  it('should keep the item and restore only the count when marking an arrived notification fails', async () => {
    mark.mockRejectedValue(new Error())
    show()
    await connected()
    await open()
    await screen.findByText('받은 알림이 없습니다')
    unread.mockResolvedValue({ broadcastIds: [8] })

    receive(8)

    await waitFor(() => expect(badge()).toBe('1'))
    expect(mark).toHaveBeenCalledWith([8])
    expect(screen.getByText('방송 8')).toBeTruthy()
    expect(screen.queryByRole('alert')).toBeNull()
    expect(screen.queryByRole('status')).toBeNull()
  })

  it('should show the signed out screen and stop reconnecting when the unread lookup returns 401', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    show(<Header menuExpanded={false} onMenuClick={vi.fn()} />)
    await screen.findByRole('button', { name: '알림' })
    await connected()
    unread.mockRejectedValue(new ApiError(401, null))
    vi.mocked(fetchMe).mockRejectedValue(new ApiError(401, null))

    act(() => FakeEventSource.latest().reject())
    await act(() => vi.advanceTimersByTimeAsync(2000))

    await screen.findByText('로그인')
    expect(screen.queryByRole('button', { name: '알림' })).toBeNull()
    await act(() => vi.advanceTimersByTimeAsync(60_000))
    expect(FakeEventSource.instances).toHaveLength(1)
    expect(unread).toHaveBeenCalledTimes(2)
  })
})

describe('Header', () => {
  it('should show 99 and open the inbox when 99 are unread', async () => {
    unread.mockResolvedValue({ broadcastIds: ids(99) })
    show(<Header menuExpanded={false} onMenuClick={vi.fn()} />)
    await screen.findByText('99')
    await open()
    await screen.findByText('받은 알림이 없습니다')
  })

  it('should show 99+ when 100 are unread', async () => {
    unread.mockResolvedValue({ broadcastIds: ids(100) })
    show(<Header menuExpanded={false} onMenuClick={vi.fn()} />)
    await screen.findByText('99+')
  })

  it('should hide both header bells when logged out', async () => {
    vi.mocked(fetchMe).mockRejectedValue(new Error('401'))
    show(<><Header menuExpanded={false} onMenuClick={vi.fn()} /><StudioHeader onMenuClick={vi.fn()} /></>)
    await screen.findByText('로그인')
    expect(screen.queryAllByRole('button', { name: '알림' })).toHaveLength(0)
    expect(unread).not.toHaveBeenCalled()
  })
})

describe('StudioHeader', () => {
  it('should show 99 and then 99+ and open the same inbox when the count reaches 100', async () => {
    unread.mockResolvedValueOnce({ broadcastIds: ids(99) }).mockResolvedValue({ broadcastIds: ids(100) })
    show(<StudioHeader onMenuClick={vi.fn()} />)
    await screen.findByText('99')
    vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('visible')
    fireEvent(document, new Event('visibilitychange'))
    await screen.findByText('99+')
    await open()
    await screen.findByText('받은 알림이 없습니다')
  })
})
