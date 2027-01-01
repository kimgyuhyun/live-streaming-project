import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchFollowStatus } from '../api/follows.ts'
import { ChatOpenButtons, HlsPlayer, PlayerArea } from './LivePlayer.tsx'

vi.mock('../api/follows.ts', () => ({ fetchFollowStatus: vi.fn(), follow: vi.fn(), unfollow: vi.fn() }))
// 팝업 안쪽은 DonationModal.test.tsx가 본다. 여기서는 열렸는지만 본다
vi.mock('../components/DonationModal.tsx', () => ({ default: () => <div role="dialog" aria-label="후원 팝업" /> }))

// jsdom에는 MediaSource가 없어 진짜 hls.js는 돌지 않는다. 받은 호출만 기록하는 가짜로 바꾼다
const hls = vi.hoisted(() => ({
  supported: true,
  instances: [] as Array<{
    loadSource: (src: string) => void
    attachMedia: (video: HTMLVideoElement) => void
    destroy: () => void
    startLoad: () => void
    stopLoad: () => void
    recoverMediaError: () => void
    on: (event: string, listener: (event: string, data: object) => void) => void
  }>,
}))

vi.mock('hls.js', () => ({
  default: class FakeHls {
    static isSupported = () => hls.supported
    static Events = { ERROR: 'hlsError', MANIFEST_PARSED: 'hlsManifestParsed', FRAG_BUFFERED: 'hlsFragBuffered' }
    static ErrorTypes = { NETWORK_ERROR: 'networkError', MEDIA_ERROR: 'mediaError' }
    on = vi.fn()
    recoverMediaError = vi.fn()
    loadSource = vi.fn()
    attachMedia = vi.fn()
    destroy = vi.fn()
    startLoad = vi.fn()
    stopLoad = vi.fn()
    constructor() {
      hls.instances.push(this)
    }
  },
}))

beforeEach(() => {
  hls.supported = true
  hls.instances.length = 0
  localStorage.clear()
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

const SRC = '/hls/live/7/index.m3u8'
const OTHER_SRC = '/hls/live/8/index.m3u8'
// 주소 뒤에 브라우저 번호와 재생 번호가 붙는다(#179)
const NUMBERED_SRC = /^\/hls\/live\/7\/index\.m3u8\?v=[A-Za-z0-9_-]{22}&p=[A-Za-z0-9_-]{22}$/
const NUMBER = /^[A-Za-z0-9_-]{22}$/

// 지금까지 연 주소. 번호는 이름으로 꺼낸다
function openedAddresses() {
  return hls.instances.flatMap(({ loadSource }) => vi.mocked(loadSource).mock.calls).map(([address]) => {
    const { pathname, searchParams } = new URL(address, 'http://localhost')
    return { pathname, v: searchParams.get('v'), p: searchParams.get('p') }
  })
}

describe('HlsPlayer', () => {
  it('should load the HLS address into hls.js and attach it to the video when hls.js is supported', () => {
    const { container } = render(<HlsPlayer src={SRC} />)

    expect(hls.instances[0].loadSource).toHaveBeenCalledWith(expect.stringMatching(NUMBERED_SRC))
    expect(hls.instances[0].attachMedia).toHaveBeenCalledWith(container.querySelector('video'))
  })

  it('should set the HLS address as the video source when the browser plays HLS without hls.js', () => {
    hls.supported = false

    const { container } = render(<HlsPlayer src={SRC} />)

    expect(container.querySelector('video')?.getAttribute('src')).toMatch(NUMBERED_SRC)
  })

  it('should stop loading when the video is paused', () => {
    const { container } = render(<HlsPlayer src={SRC} />)
    const video = container.querySelector('video')!

    fireEvent.pause(video)

    expect(hls.instances[0].stopLoad).toHaveBeenCalledOnce()
  })

  it('should restart loading when the video resumes after a pause', () => {
    const { container } = render(<HlsPlayer src={SRC} />)
    const video = container.querySelector('video')!
    fireEvent.pause(video)

    fireEvent.play(video)

    expect(hls.instances[0].startLoad).toHaveBeenCalledOnce()
  })

  it('should destroy the hls.js instance when the player is removed', () => {
    const { unmount } = render(<HlsPlayer src={SRC} />)

    unmount()

    expect(hls.instances[0].destroy).toHaveBeenCalled()
  })
})

describe('HlsPlayer watch numbers', () => {
  it('should add one 22-character v and one 22-character p to the address when the video opens', () => {
    render(<HlsPlayer src={SRC} />)

    const [address] = vi.mocked(hls.instances[0].loadSource).mock.calls[0]
    const params = new URLSearchParams(address.split('?')[1])
    expect(params.getAll('v')).toEqual([expect.stringMatching(NUMBER)])
    expect(params.getAll('p')).toEqual([expect.stringMatching(NUMBER)])
    expect(params.get('v')).not.toBe(params.get('p'))
  })

  it('should keep v and change p when the page is opened again', () => {
    render(<HlsPlayer src={SRC} />).unmount()
    render(<HlsPlayer src={SRC} />)

    const [first, second] = openedAddresses()
    expect(first.v).toMatch(NUMBER)
    expect(second.v).toBe(first.v)
    expect(second.p).toMatch(NUMBER)
    expect(second.p).not.toBe(first.p)
  })

  it('should keep v and use a new p for each visit when moving to another channel and back', () => {
    const { rerender } = render(<HlsPlayer src={SRC} />)
    rerender(<HlsPlayer src={OTHER_SRC} />)
    rerender(<HlsPlayer src={SRC} />)

    const opened = openedAddresses()
    expect(opened.map(({ pathname }) => pathname)).toEqual([SRC, OTHER_SRC, SRC])
    expect(opened[0].v).toMatch(NUMBER)
    expect(new Set(opened.map(({ v }) => v)).size).toBe(1)
    expect(new Set(opened.map(({ p }) => p)).size).toBe(3)
  })

  it('should keep the opened address when the video is paused and resumed and the page renders again', () => {
    const { container, rerender } = render(<HlsPlayer src={SRC} />)
    const video = container.querySelector('video')!

    fireEvent.pause(video)
    fireEvent.play(video)
    rerender(<HlsPlayer src={SRC} theater />)

    expect(hls.instances[0].startLoad).toHaveBeenCalledOnce()
    expect(openedAddresses()).toEqual([
      { pathname: SRC, v: expect.stringMatching(NUMBER), p: expect.stringMatching(NUMBER) },
    ])
  })

  it('should still open the video with valid numbers when localStorage cannot be used', () => {
    vi.spyOn(window, 'localStorage', 'get').mockImplementation(() => {
      throw new DOMException('denied', 'SecurityError')
    })

    render(<HlsPlayer src={SRC} />)

    expect(hls.instances[0].loadSource).toHaveBeenCalledWith(expect.stringMatching(NUMBERED_SRC))
  })

  it('should replace the stored viewer number when its shape is wrong', () => {
    localStorage.setItem('viewer-number', 'short&p=x')

    render(<HlsPlayer src={SRC} />)

    const [{ v }] = openedAddresses()
    expect(v).toMatch(NUMBER)
    expect(localStorage.getItem('viewer-number')).toBe(v)
  })
})

describe('HlsPlayer recovery', () => {
  const NETWORK_ERROR = { type: 'networkError', fatal: true }
  const MEDIA_ERROR = { type: 'mediaError', fatal: true }

  beforeEach(() => {
    vi.useFakeTimers()
    // 흩뜨리는 시간을 0으로 두어 간격만 본다
    vi.spyOn(Math, 'random').mockReturnValue(0)
    vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  function renderPlayer() {
    const view = render(<HlsPlayer src={SRC} />)
    return { ...view, player: hls.instances[0], video: view.container.querySelector('video')! }
  }

  // hls.js가 보내는 알림을 흉내 낸다
  function emit(event: string, data: object = {}) {
    for (const [name, listener] of vi.mocked(hls.instances[0].on).mock.calls) {
      if (name === event) listener(event, data)
    }
  }

  // 자동 재생이 막히면 영상은 받았지만 멈춰 있다
  function blockAutoplay(video: HTMLVideoElement) {
    Object.defineProperty(video, 'readyState', { value: HTMLMediaElement.HAVE_ENOUGH_DATA })
  }

  it('should open the same address again one second after the stream breaks', () => {
    const { player } = renderPlayer()

    emit('hlsError', NETWORK_ERROR)
    vi.advanceTimersByTime(999)
    expect(player.loadSource).toHaveBeenCalledOnce()
    vi.advanceTimersByTime(1)

    const calls = vi.mocked(player.loadSource).mock.calls
    expect(calls).toHaveLength(2)
    expect(calls[1]).toEqual(calls[0])
  })

  it('should keep playing after one retry when opening the video is rejected with 429', () => {
    const { player } = renderPlayer()
    emit('hlsError', { ...NETWORK_ERROR, details: 'manifestLoadError', response: { code: 429 } })
    vi.advanceTimersByTime(1000)

    emit('hlsManifestParsed')
    emit('hlsFragBuffered')
    vi.advanceTimersByTime(60_000)

    expect(player.loadSource).toHaveBeenCalledTimes(2)
  })

  it('should leave errors that hls.js handles itself alone', () => {
    const { player } = renderPlayer()

    emit('hlsError', { type: 'networkError', fatal: false })
    vi.advanceTimersByTime(60_000)

    expect(player.loadSource).toHaveBeenCalledOnce()
  })

  it('should double the wait up to 30 seconds while opening keeps failing', () => {
    const { player } = renderPlayer()
    const waits: number[] = []

    for (let attempt = 1; attempt <= 7; attempt++) {
      emit('hlsError', NETWORK_ERROR)
      const failedAt = performance.now()
      vi.mocked(player.loadSource).mockImplementation(() => void waits.push(performance.now() - failedAt))
      vi.advanceTimersByTime(40_000)
    }

    expect(waits).toEqual([1000, 2000, 4000, 8000, 16_000, 30_000, 30_000])
  })

  it('should spread retries by a random time', () => {
    const { player } = renderPlayer()
    vi.mocked(Math.random).mockReturnValue(0.5)

    emit('hlsError', NETWORK_ERROR)
    vi.advanceTimersByTime(1499)
    expect(player.loadSource).toHaveBeenCalledOnce()
    vi.advanceTimersByTime(1)

    expect(player.loadSource).toHaveBeenCalledTimes(2)
  })

  it('should wait one second again when the video was received after a retry', () => {
    const { player } = renderPlayer()
    emit('hlsError', NETWORK_ERROR)
    vi.advanceTimersByTime(1000)
    emit('hlsError', NETWORK_ERROR)
    vi.advanceTimersByTime(2000)
    emit('hlsFragBuffered')

    emit('hlsError', NETWORK_ERROR)
    vi.advanceTimersByTime(1000)

    expect(player.loadSource).toHaveBeenCalledTimes(4)
  })

  it('should recover from a media error without opening the address again', () => {
    const { player } = renderPlayer()

    emit('hlsError', MEDIA_ERROR)
    vi.advanceTimersByTime(60_000)

    expect(player.recoverMediaError).toHaveBeenCalledOnce()
    expect(player.loadSource).toHaveBeenCalledOnce()
  })

  // hls.js는 치명적 오류에서 먼저 받기를 멈춘다. 되살리기만 하면 목록을 다시 받지 않아 영상이 멈춘 채 남는다
  it('should restart loading right after the media recovery when a fatal media error arrives while playing', () => {
    const { player } = renderPlayer()

    emit('hlsError', MEDIA_ERROR)

    expect(player.startLoad).toHaveBeenCalledOnce()
    const [recovered] = vi.mocked(player.recoverMediaError).mock.invocationCallOrder
    const [restarted] = vi.mocked(player.startLoad).mock.invocationCallOrder
    expect(restarted).toBeGreaterThan(recovered)
  })

  it('should wait and open the address again when the media error comes back right after the recovery', () => {
    const { player } = renderPlayer()
    emit('hlsError', MEDIA_ERROR)
    emit('hlsFragBuffered')

    emit('hlsError', MEDIA_ERROR)
    expect(player.loadSource).toHaveBeenCalledOnce()
    vi.advanceTimersByTime(1000)

    expect(player.recoverMediaError).toHaveBeenCalledOnce()
    expect(player.loadSource).toHaveBeenCalledTimes(2)
  })

  // 다시 열면 브라우저가 영상을 멈춘 상태로 되돌린다. 그대로 두면 정지 버튼이 재생으로 동작한다
  it('should ask the video to play when the address is opened again', () => {
    renderPlayer()

    emit('hlsError', NETWORK_ERROR)
    expect(HTMLMediaElement.prototype.play).not.toHaveBeenCalled()
    vi.advanceTimersByTime(1000)

    expect(HTMLMediaElement.prototype.play).toHaveBeenCalledOnce()
  })

  it('should cancel the waiting retry when the viewer pauses and open again when the viewer plays', () => {
    const { player, video } = renderPlayer()
    emit('hlsError', NETWORK_ERROR)
    fireEvent.pause(video)
    vi.advanceTimersByTime(120_000)
    expect(player.loadSource).toHaveBeenCalledOnce()

    fireEvent.play(video)

    const calls = vi.mocked(player.loadSource).mock.calls
    expect(calls).toHaveLength(2)
    expect(calls[1]).toEqual(calls[0])
  })

  it.each([['networkError', NETWORK_ERROR], ['mediaError', MEDIA_ERROR]])(
    'should not touch the stream when a %s arrives while the viewer has paused',
    (_type, error) => {
      const { player, video } = renderPlayer()
      fireEvent.pause(video)

      emit('hlsError', error)
      vi.advanceTimersByTime(120_000)

      expect(player.recoverMediaError).not.toHaveBeenCalled()
      expect(player.loadSource).toHaveBeenCalledOnce()
      fireEvent.play(video)
      expect(player.loadSource).toHaveBeenCalledTimes(2)
    },
  )

  it('should open again when the viewer pauses before the reopened stream answered and then plays', () => {
    const { player, video } = renderPlayer()
    emit('hlsError', NETWORK_ERROR)
    vi.advanceTimersByTime(1000)
    fireEvent.pause(video)

    fireEvent.play(video)

    expect(player.loadSource).toHaveBeenCalledTimes(3)
    expect(player.startLoad).not.toHaveBeenCalled()
  })

  it('should only restart loading when the viewer pauses after the reopened stream answered and then plays', () => {
    const { player, video } = renderPlayer()
    emit('hlsError', NETWORK_ERROR)
    vi.advanceTimersByTime(1000)
    emit('hlsManifestParsed')
    fireEvent.pause(video)

    fireEvent.play(video)

    expect(player.loadSource).toHaveBeenCalledTimes(2)
    expect(player.startLoad).toHaveBeenCalledOnce()
  })

  it('should not start a blocked video by itself when the stream breaks, and open again when the viewer plays', () => {
    const { player, video } = renderPlayer()
    blockAutoplay(video)

    emit('hlsError', NETWORK_ERROR)
    vi.advanceTimersByTime(120_000)
    expect(player.loadSource).toHaveBeenCalledOnce()
    expect(HTMLMediaElement.prototype.play).not.toHaveBeenCalled()

    fireEvent.play(video)
    expect(player.loadSource).toHaveBeenCalledTimes(2)
  })

  it('should drop the waiting retry when the player is removed', () => {
    const { player, unmount } = renderPlayer()
    emit('hlsError', NETWORK_ERROR)

    unmount()
    vi.advanceTimersByTime(60_000)

    expect(player.loadSource).toHaveBeenCalledOnce()
  })

  it('should drop the waiting retry of the previous channel when the address changes', () => {
    const { player, rerender } = renderPlayer()
    emit('hlsError', NETWORK_ERROR)

    rerender(<HlsPlayer src={OTHER_SRC} />)
    vi.advanceTimersByTime(60_000)

    expect(player.loadSource).toHaveBeenCalledOnce()
    expect(hls.instances[1].loadSource).toHaveBeenCalledOnce()
  })
})

describe('PlayerArea', () => {
  it('should show the player for /hls/live/7/index.m3u8 when the view is live', () => {
    render(<PlayerArea view="live" channelId={7} />)

    expect(hls.instances[0].loadSource).toHaveBeenCalledWith(expect.stringMatching(NUMBERED_SRC))
  })

  it('should show the offline notice instead of the player when the view is offline', () => {
    const { container } = render(<PlayerArea view="offline" channelId={7} />)

    expect(screen.queryByText('오프라인')).not.toBeNull()
    expect(container.querySelector('video')).toBeNull()
  })

  it('should show 방송이 종료되었습니다 instead of the player when the view is ended', () => {
    const { container } = render(<PlayerArea view="ended" channelId={7} />)

    expect(screen.queryByText('방송이 종료되었습니다')).not.toBeNull()
    expect(container.querySelector('video')).toBeNull()
  })
})

describe('ChatOpenButtons', () => {
  it('should open the donation popup from the donate button next to the video when the chat is collapsed', async () => {
    vi.mocked(fetchFollowStatus).mockResolvedValue({ following: false, notifying: false })
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <MemoryRouter>
          <ChatOpenButtons channelId={7} live onOpenChat={() => {}} />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    fireEvent.click(await screen.findByRole('button', { name: '후원하기' }))

    expect(screen.getByRole('dialog', { name: '후원 팝업' })).not.toBeNull()
  })
})
