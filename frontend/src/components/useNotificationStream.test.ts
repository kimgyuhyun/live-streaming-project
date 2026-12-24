import { act, cleanup, fireEvent, renderHook } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { FakeEventSource } from './fakeEventSource.ts'
import { useNotificationStream } from './useNotificationStream.ts'

const onNotification = vi.fn()
const readUnread = vi.fn<() => Promise<void>>()

function start() {
  return renderHook(() => useNotificationStream({ onNotification, readUnread }))
}

function setTab(state: 'visible' | 'hidden') {
  vi.spyOn(document, 'visibilityState', 'get').mockReturnValue(state)
  fireEvent(document, new Event('visibilitychange'))
}

beforeEach(() => {
  vi.useFakeTimers()
  vi.stubGlobal('EventSource', FakeEventSource)
  FakeEventSource.reset()
  onNotification.mockReset()
  readUnread.mockReset().mockResolvedValue()
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

describe('useNotificationStream', () => {
  it('should read unread notifications once each time the stream opens when the browser reconnects by itself', async () => {
    FakeEventSource.autoOpen = false
    start()
    const stream = FakeEventSource.latest()
    expect(stream.url).toBe('/api/me/notifications/stream')
    expect(readUnread).not.toHaveBeenCalled()
    act(() => stream.open())
    expect(readUnread).toHaveBeenCalledTimes(1)

    act(() => stream.drop())
    await act(() => vi.advanceTimersByTimeAsync(60_000))
    expect(readUnread).toHaveBeenCalledTimes(1)
    act(() => stream.open())

    expect(readUnread).toHaveBeenCalledTimes(2)
    expect(FakeEventSource.instances).toEqual([stream])
  })

  it('should close the stream while the tab is hidden and open a new one when the tab is visible again', async () => {
    start()
    await act(() => vi.advanceTimersByTimeAsync(0))
    const first = FakeEventSource.latest()
    expect(first.readyState).toBe(FakeEventSource.OPEN)

    setTab('hidden')
    await act(() => vi.advanceTimersByTimeAsync(60_000))
    expect(first.readyState).toBe(FakeEventSource.CLOSED)
    expect(FakeEventSource.instances).toHaveLength(1)

    setTab('visible')
    await act(() => vi.advanceTimersByTimeAsync(0))
    expect(FakeEventSource.instances).toHaveLength(2)
    expect(FakeEventSource.latest().readyState).toBe(FakeEventSource.OPEN)
  })

  it('should wait one second first and never more than 30 seconds when reopening keeps failing', async () => {
    FakeEventSource.autoOpen = false
    const random = vi.spyOn(Math, 'random').mockReturnValue(0)
    readUnread.mockRejectedValue(new Error('offline'))
    start()
    act(() => FakeEventSource.latest().reject())

    let attempts = 0
    async function expectNextAfter(delay: number) {
      await act(() => vi.advanceTimersByTimeAsync(delay - 1))
      expect(readUnread).toHaveBeenCalledTimes(attempts)
      await act(() => vi.advanceTimersByTimeAsync(1))
      expect(readUnread).toHaveBeenCalledTimes(++attempts)
    }
    for (const delay of [1000, 2000, 4000, 8000, 16_000, 30_000]) await expectNextAfter(delay)
    // 무작위로 더하는 시간까지 합쳐도 30초다. 앞 회차가 끝날 때 이미 정해지므로 한 번은 그대로 지나간다
    random.mockReturnValue(0.999)
    await expectNextAfter(30_000)
    await expectNextAfter(30_000)
  })

  it('should reopen after a rejected response only when the unread lookup succeeds', async () => {
    FakeEventSource.autoOpen = false
    vi.spyOn(Math, 'random').mockReturnValue(0)
    readUnread.mockRejectedValueOnce(new Error('502'))
    start()
    act(() => FakeEventSource.latest().reject())

    await act(() => vi.advanceTimersByTimeAsync(1000))
    expect(readUnread).toHaveBeenCalledTimes(1)
    expect(FakeEventSource.instances).toHaveLength(1)

    await act(() => vi.advanceTimersByTimeAsync(2000))
    expect(readUnread).toHaveBeenCalledTimes(2)
    expect(FakeEventSource.instances).toHaveLength(2)

    // 열리면 한 번 더 읽고, 다음 실패는 다시 1초부터 센다
    act(() => FakeEventSource.latest().open())
    expect(readUnread).toHaveBeenCalledTimes(3)
    act(() => FakeEventSource.latest().reject())
    await act(() => vi.advanceTimersByTimeAsync(1000))
    expect(FakeEventSource.instances).toHaveLength(3)
  })

  it('should read unread notifications again after the retry delay when the lookup right after the stream opens fails without a 401', async () => {
    vi.spyOn(Math, 'random').mockReturnValue(0)
    readUnread.mockRejectedValueOnce(new Error('503'))
    start()
    await act(() => vi.advanceTimersByTimeAsync(999))
    expect(readUnread).toHaveBeenCalledTimes(1)

    await act(() => vi.advanceTimersByTimeAsync(1))
    // 다시 열기 전에 한 번, 열린 뒤에 한 번 읽는다
    expect(readUnread).toHaveBeenCalledTimes(3)
    // 열린 연결은 늘 하나다
    expect(FakeEventSource.instances.map(stream => stream.readyState))
      .toEqual([FakeEventSource.CLOSED, FakeEventSource.OPEN])
  })
})
