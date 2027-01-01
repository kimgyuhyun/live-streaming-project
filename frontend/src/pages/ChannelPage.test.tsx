import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { createMemoryRouter, MemoryRouter, Route, RouterProvider, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchChannel, type ChannelResponse } from '../api/channels.ts'
import { ApiError } from '../api/client.ts'
import { fetchFollowStatus, follow, unfollow } from '../api/follows.ts'
import { LIVE_POLL_INTERVAL_MS } from './broadcastView.ts'
import ChannelPage from './ChannelPage.tsx'

// 시청 주소 뒤에 브라우저 번호와 재생 번호가 붙는다(#179)
const NUMBERED_SRC = /^\/hls\/live\/7\/index\.m3u8\?v=[A-Za-z0-9_-]{22}&p=[A-Za-z0-9_-]{22}$/

vi.mock('../api/channels.ts', () => ({ fetchChannel: vi.fn() }))
vi.mock('../api/follows.ts', () => ({ fetchFollowStatus: vi.fn(), follow: vi.fn(), unfollow: vi.fn() }))

// jsdom에는 MediaSource가 없다. 플레이어는 받은 호출만 기록하는 가짜 hls.js로 그린다
const hls = vi.hoisted(() => ({ instances: [] as Array<{ loadSource: (src: string) => void }> }))

vi.mock('hls.js', () => ({
  default: class FakeHls {
    static isSupported = () => true
    static Events = { ERROR: 'hlsError', MANIFEST_PARSED: 'hlsManifestParsed', FRAG_BUFFERED: 'hlsFragBuffered' }
    static ErrorTypes = { NETWORK_ERROR: 'networkError', MEDIA_ERROR: 'mediaError' }
    on = vi.fn()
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

const fetchChannelMock = vi.mocked(fetchChannel)
const fetchFollowStatusMock = vi.mocked(fetchFollowStatus)
const followMock = vi.mocked(follow)
const unfollowMock = vi.mocked(unfollow)

// 팔로잉을 누른 뒤 뜨는 팔로우 취소 안내에서 팔로우 취소를 누른다
function confirmUnfollow() {
  fireEvent.click(within(screen.getByRole('dialog', { name: '팔로우 취소 안내' })).getByRole('button', { name: '팔로우 취소' }))
}

function channel(live: boolean, demo = false, followerCount = 0, viewerCount = 0): ChannelResponse {
  return { id: 7, name: '하늘', description: '', live, title: '오늘은 노래', demo, followerCount, viewerCount, category: null, tags: [], links: [], images: { profile: null, preview: null, banner: null } }
}

async function advanceViewerTime(milliseconds: number) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(milliseconds)
  })
}

function renderPage() {
  return render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={['/channels/7']}>
        <Routes>
          <Route path="/channels/:channelId" element={<ChannelPage />} />
          <Route path="/login" element={<p>로그인 화면</p>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  // 폴링(5초)을 기다리지 않고 시계를 넘긴다. 테스트 도구의 대기(waitFor)는 그대로 흐르게 둔다
  vi.useFakeTimers({ shouldAdvanceTime: true })
  fetchChannelMock.mockReset()
  // 따로 정하지 않으면 팔로우하지 않은 회원으로 본다
  fetchFollowStatusMock.mockReset().mockResolvedValue({ following: false, notifying: false })
  followMock.mockReset().mockResolvedValue(undefined)
  unfollowMock.mockReset().mockResolvedValue(undefined)
  hls.instances.length = 0
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
})

describe('ChannelPage', () => {
  it('should show the profile image, and the banner below the social links', async () => {
    fetchChannelMock.mockResolvedValue({
      ...channel(false),
      links: ['https://example.com/a'],
      images: { profile: 'face', preview: null, banner: 'wide' },
    })
    const { container } = renderPage()

    const banner = await screen.findByRole('img', { name: '채널 배너' })
    expect(banner.getAttribute('src')).toBe('/images/wide.jpg')
    expect(container.querySelector('img[src="/images/face.jpg"]')).not.toBeNull()
    const links = screen.getByRole('list', { name: '소셜 링크' })
    expect(links.compareDocumentPosition(banner)).toBe(Node.DOCUMENT_POSITION_FOLLOWING)
  })

  it('should show ordered host names below the description with safe new-tab links', async () => {
    const links = ['https://www.youtube.com/@a', 'https://instagram.com/a']
    fetchChannelMock.mockResolvedValue({ ...channel(false), description: '안녕하세요', links })
    renderPage()

    const about = await screen.findByText('안녕하세요')
    const row = screen.getByRole('list', { name: '소셜 링크' })
    expect(about.nextElementSibling).toBe(row)
    expect(within(row).getAllByRole('link').map((link) => [
      link.textContent, link.getAttribute('href'), link.getAttribute('target'), link.getAttribute('rel'),
    ])).toEqual([
      ['youtube.com', links[0], '_blank', 'noopener noreferrer'],
      ['instagram.com', links[1], '_blank', 'noopener noreferrer'],
    ])
  })

  it('should omit the social links row when there are no links', async () => {
    fetchChannelMock.mockResolvedValue({ ...channel(false), description: '안녕하세요' })
    renderPage()

    await screen.findByText('안녕하세요')

    expect(screen.queryByRole('list', { name: '소셜 링크' })).toBeNull()
  })

  it('should preserve a visible hostname when removing www would leave the label empty', async () => {
    const link = 'https://www./'
    fetchChannelMock.mockResolvedValue({ ...channel(false), links: [link] })
    renderPage()

    const row = await screen.findByRole('list', { name: '소셜 링크' })
    expect(within(row).getByRole('link', { name: 'www.' }).getAttribute('href')).toBe(link)
  })

  it('should show the saved tags in order immediately under the title on an offline channel', async () => {
    const tagged = { ...channel(false), tags: ['롤', '랭크'] }
    fetchChannelMock.mockResolvedValue(tagged)
    renderPage()

    const title = await screen.findByRole('heading', { name: '오늘은 노래' })
    const list = screen.getByRole('list', { name: '방송 태그' })
    expect(title.parentElement?.nextElementSibling).toBe(list)
    expect(within(list).getAllByRole('listitem').map((item) => item.textContent)).toEqual(['롤', '랭크'])
  })

  it('should omit the tag list on an untagged channel', async () => {
    const untagged = { ...channel(false), tags: [] }
    fetchChannelMock.mockResolvedValue(untagged)
    renderPage()

    await screen.findByRole('heading', { name: '오늘은 노래' })

    expect(screen.queryByRole('list', { name: '방송 태그' })).toBeNull()
  })

  it('should show the chosen category next to the broadcast title and omit it when unset', async () => {
    const categorized = { ...channel(true), category: { id: 1, name: '리그 오브 레전드' } }
    const uncategorized = { ...channel(true), category: null }
    fetchChannelMock.mockResolvedValue(categorized)
    renderPage()

    const title = await screen.findByRole('heading', { name: '오늘은 노래' })
    expect(within(title.parentElement as HTMLElement).getByText('리그 오브 레전드')).not.toBeNull()
    cleanup()
    fetchChannelMock.mockResolvedValue(uncategorized)
    renderPage()
    await screen.findByRole('heading', { name: '오늘은 노래' })
    expect(screen.queryByText('리그 오브 레전드')).toBeNull()
  })

  it('should show the player and the broadcast title when a visitor opens a live channel', async () => {
    fetchChannelMock.mockResolvedValue(channel(true))

    const { container } = renderPage()

    expect(await screen.findByText('오늘은 노래')).not.toBeNull()
    expect(container.querySelector('video')).not.toBeNull()
  })

  it('should load /hls/live/7/index.m3u8 into the player when a visitor opens live channel 7', async () => {
    fetchChannelMock.mockResolvedValue(channel(true))

    renderPage()

    await waitFor(() => expect(hls.instances[0]?.loadSource).toHaveBeenCalledWith(expect.stringMatching(NUMBERED_SRC)))
  })

  it('should open the numbered address only once when the channel is polled every five seconds', async () => {
    fetchChannelMock.mockResolvedValue(channel(true))
    renderPage()
    await waitFor(() => expect(hls.instances[0]?.loadSource).toHaveBeenCalledWith(expect.stringMatching(NUMBERED_SRC)))

    await vi.advanceTimersByTimeAsync(11_000)

    expect(fetchChannelMock.mock.calls.length).toBeGreaterThanOrEqual(3)
    expect(hls.instances).toHaveLength(1)
    expect(hls.instances[0].loadSource).toHaveBeenCalledOnce()
  })

  it('should not ask for the channel again before 5 seconds pass while the channel is live', async () => {
    fetchChannelMock.mockResolvedValue(channel(true))
    const { container } = renderPage()
    await waitFor(() => expect(container.querySelector('video')).not.toBeNull())

    // shouldAdvanceTime이라 실제로 흐른 몇 ms도 시계에 더해진다. 5초 직전은 여유를 두고 4.5초로 본다
    await vi.advanceTimersByTimeAsync(4500)
    const callsBefore = fetchChannelMock.mock.calls.length
    await vi.advanceTimersByTimeAsync(500)

    expect([callsBefore, fetchChannelMock.mock.calls.length]).toEqual([1, 2])
  })

  it('should ask for the channel again exactly when 5 seconds pass while the channel is live', async () => {
    // 실제 시간이 시계에 더해지지 않게 순수 가짜 시계로 바꾼다. 대기는 0ms씩 흘려 처리한다
    vi.useRealTimers()
    vi.useFakeTimers()
    fetchChannelMock.mockResolvedValue(channel(true))
    const { container } = renderPage()
    for (let i = 0; i < 10 && container.querySelector('video') === null; i++) {
      await vi.advanceTimersByTimeAsync(0)
    }

    await vi.advanceTimersByTimeAsync(4999)
    const callsBefore = fetchChannelMock.mock.calls.length
    await vi.advanceTimersByTimeAsync(1)

    expect([callsBefore, fetchChannelMock.mock.calls.length]).toEqual([1, 2])
  })

  it('should refresh the first live viewer count within ten seconds with only one extra request', async () => {
    vi.useRealTimers()
    vi.useFakeTimers()
    const enteredAt = Date.now()
    const requestTimes: number[] = []
    fetchChannelMock.mockImplementation(async () => {
      const elapsed = Date.now() - enteredAt
      requestTimes.push(elapsed)
      return channel(true, false, 0, elapsed >= 8000 ? 1 : 2)
    })
    const { container } = renderPage()
    await advanceViewerTime(400)
    fireEvent.play(container.querySelector('video')!)

    await advanceViewerTime(8500)
    expect(screen.getByText('2명 시청 중')).not.toBeNull()
    await advanceViewerTime(250)

    expect(screen.queryByText('1명 시청 중')).not.toBeNull()
    expect(requestTimes).toEqual([0, 5000, 9000])
    await advanceViewerTime(5000)
    expect(requestTimes).toEqual([0, 5000, 9000, 14000])
  })

  it('should refresh the viewer count within ten seconds of the latest playback change', async () => {
    vi.useRealTimers()
    vi.useFakeTimers()
    const enteredAt = Date.now()
    const requestTimes: number[] = []
    fetchChannelMock.mockImplementation(async () => {
      const elapsed = Date.now() - enteredAt
      requestTimes.push(elapsed)
      return channel(true, false, 0, elapsed >= 33100 || elapsed < 20100 ? 2 : 1)
    })
    const { container } = renderPage()
    await advanceViewerTime(12000)
    const video = container.querySelector('video')!
    fireEvent.play(video)
    fireEvent.pause(video)
    await advanceViewerTime(9200)

    expect(screen.queryByText('1명 시청 중')).not.toBeNull()
    expect(requestTimes.filter((time) => time >= 20000)).toEqual([21000])

    await advanceViewerTime(1800)
    fireEvent.play(video)
    await advanceViewerTime(1000)
    fireEvent.pause(video)
    await advanceViewerTime(1000)
    fireEvent.play(video)
    await advanceViewerTime(9200)

    expect(screen.queryByText('2명 시청 중')).not.toBeNull()
    expect(requestTimes.filter((time) => time >= 32000)).toEqual([34000])
  })

  it('should cancel the extra viewer count refresh when the channel page unmounts', async () => {
    vi.useRealTimers()
    vi.useFakeTimers()
    fetchChannelMock.mockResolvedValue(channel(true))
    const mounted = renderPage()
    await advanceViewerTime(9200)
    expect(fetchChannelMock).toHaveBeenCalledTimes(3)
    mounted.unmount()
    fetchChannelMock.mockClear()

    const leaving = renderPage()
    await advanceViewerTime(5200)
    expect(fetchChannelMock).toHaveBeenCalledTimes(2)
    leaving.unmount()
    await advanceViewerTime(5000)

    expect(fetchChannelMock).toHaveBeenCalledTimes(2)
  })

  it('should show the offline notice without a player when a visitor opens an offline channel', async () => {
    fetchChannelMock.mockResolvedValue(channel(false))

    const { container } = renderPage()

    expect(await screen.findByText('오프라인')).not.toBeNull()
    expect(container.querySelector('video')).toBeNull()
  })

  it('should replace the player with 방송이 종료되었습니다 when the next poll says the channel is no longer live', async () => {
    fetchChannelMock.mockResolvedValueOnce(channel(true)).mockResolvedValue(channel(false))
    const { container } = renderPage()
    await waitFor(() => expect(container.querySelector('video')).not.toBeNull())

    await vi.advanceTimersByTimeAsync(LIVE_POLL_INTERVAL_MS)

    expect(await screen.findByText('방송이 종료되었습니다')).not.toBeNull()
    expect(container.querySelector('video')).toBeNull()
  })

  // 시계를 넘기며 채널을 물은 시각(첫 조회부터 잰 밀리초)을 모은다
  function recordRequests(answer: (elapsed: number) => ChannelResponse): number[] {
    vi.useRealTimers()
    vi.useFakeTimers()
    const enteredAt = Date.now()
    const requestTimes: number[] = []
    fetchChannelMock.mockImplementation(async () => {
      const elapsed = Date.now() - enteredAt
      requestTimes.push(elapsed)
      return answer(elapsed)
    })
    return requestTimes
  }

  // act는 끝날 때 화면을 다시 그린다. 화면이 바뀌어야 다음 조회가 정해지므로 조금씩 넘긴다
  async function advanceInSteps(milliseconds: number) {
    for (let passed = 0; passed < milliseconds; passed += 100) await advanceViewerTime(100)
  }

  it('should switch back to the player without a reload when the broadcast returns within a minute after it ended', async () => {
    const requestTimes = recordRequests((elapsed) => channel(elapsed < 5000 || elapsed >= 30_000))
    const { container } = renderPage()
    await advanceInSteps(5200)
    expect(screen.queryByText('방송이 종료되었습니다')).not.toBeNull()

    await advanceInSteps(30_500)

    expect(container.querySelector('video')).not.toBeNull()
    expect(screen.queryByText('방송이 종료되었습니다')).toBeNull()
    const asked = requestTimes.filter((time) => time > 6000)
    expect(asked.map((time) => Math.floor(time / 1000))).toEqual([15, 25, 35])
    const opened = hls.instances.map(({ loadSource }) => vi.mocked(loadSource).mock.calls[0][0])
    expect(opened).toHaveLength(2)
    expect(opened[1]).not.toBe(opened[0])
  })

  it('should stop asking one minute after the broadcast ended when it does not return', async () => {
    const requestTimes = recordRequests((elapsed) => channel(elapsed < 5000))
    renderPage()

    await advanceInSteps(180_000)

    const asked = requestTimes.filter((time) => time > 6000)
    expect(asked.length).toBeGreaterThanOrEqual(5)
    expect(asked.at(-1)).toBeLessThanOrEqual(65_200)
  })

  it('should keep asking within the minute when one request after the end fails', async () => {
    const requestTimes = recordRequests((elapsed) => {
      if (elapsed >= 10_000 && elapsed < 20_000) throw new Error('network')
      return channel(elapsed < 5000 || elapsed >= 20_000)
    })
    const { container } = renderPage()

    await advanceInSteps(26_000)

    expect(requestTimes.filter((time) => time >= 10_000 && time < 20_000)).toHaveLength(1)
    expect(container.querySelector('video')).not.toBeNull()
  })

  it('should give a new minute when the broadcast returns and ends again', async () => {
    // 5초에 끝나고 45초에 돌아왔다가 50초에 다시 끝난다. 처음 1분은 65초에 끝난다
    const requestTimes = recordRequests((elapsed) => channel(elapsed < 5000 || (elapsed >= 45_000 && elapsed < 50_000)))
    renderPage()

    await advanceInSteps(200_000)

    expect(requestTimes.at(-1)).toBeGreaterThan(95_000)
    expect(requestTimes.at(-1)).toBeLessThanOrEqual(111_000)
  })

  it('should not ask again when the channel was offline from the start', async () => {
    const requestTimes = recordRequests(() => channel(false))
    renderPage()

    await advanceInSteps(120_000)

    expect(requestTimes).toEqual([0])
  })

  it.each([['live', 2000], ['ended', 6000]])(
    'should show 오프라인 and not keep asking when moving from a channel that is %s to an offline channel',
    async (_state, leftAt) => {
      recordRequests((elapsed) => channel(elapsed < 5000))
      const router = createMemoryRouter([{ path: '/channels/:channelId', element: <ChannelPage /> }], {
        initialEntries: ['/channels/7'],
      })
      render(
        <QueryClientProvider client={new QueryClient()}>
          <RouterProvider router={router} />
        </QueryClientProvider>,
      )
      await advanceInSteps(leftAt)
      fetchChannelMock.mockClear()
      fetchChannelMock.mockImplementation(async (id) => ({ ...channel(false), id }))

      await act(() => router.navigate('/channels/8'))
      await advanceInSteps(120_000)

      expect(screen.queryByText('오프라인')).not.toBeNull()
      expect(fetchChannelMock.mock.calls).toEqual([[8]])
    },
  )

  it('should keep the player when one poll fails while the channel is live', async () => {
    fetchChannelMock.mockResolvedValueOnce(channel(true)).mockRejectedValueOnce(new Error('network'))
    const { container } = renderPage()
    await waitFor(() => expect(container.querySelector('video')).not.toBeNull())

    await vi.advanceTimersByTimeAsync(LIVE_POLL_INTERVAL_MS)
    await waitFor(() => expect(fetchChannelMock).toHaveBeenCalledTimes(2))
    await vi.advanceTimersByTimeAsync(0)

    expect(container.querySelector('video')).not.toBeNull()
  })

  it('should show the demo channel label when a visitor opens a demo channel', async () => {
    fetchChannelMock.mockResolvedValue(channel(true, true))

    renderPage()

    expect(await screen.findByText('데모 채널')).not.toBeNull()
  })

  it('should not show the demo channel label when a visitor opens a channel that is not a demo', async () => {
    fetchChannelMock.mockResolvedValue(channel(true, false))

    renderPage()
    await screen.findByText('오늘은 노래')

    expect(screen.queryByText('데모 채널')).toBeNull()
  })

  it('should show the demo channel label when the demo channel is offline', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, true))

    renderPage()
    await screen.findByText('오프라인')

    expect(screen.queryByText('데모 채널')).not.toBeNull()
  })

  it('should show the message from the error body when the channel request is rejected with 429', async () => {
    // nginx가 IP당 요청 수를 넘기면 이 본문으로 429를 준다(#31)
    fetchChannelMock.mockRejectedValue(
      new ApiError(429, { code: 'RATE_LIMITED', message: '요청이 너무 많습니다. 잠시 후 다시 시도해 주세요' }),
    )

    renderPage()

    expect(await screen.findByText('요청이 너무 많습니다. 잠시 후 다시 시도해 주세요')).not.toBeNull()
  })

  it('should show 팔로워 3명 when the channel has 3 followers', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, false, 3))

    renderPage()

    expect(await screen.findByText('팔로워 3명')).not.toBeNull()
  })

  it('should show 팔로잉 when the member already follows the channel', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, false, 3))
    fetchFollowStatusMock.mockResolvedValue({ following: true, notifying: true })

    renderPage()

    expect(await screen.findByRole('button', { name: '팔로잉' })).not.toBeNull()
  })

  it('should change the button to 팔로잉 when a member clicks 팔로우', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, false, 3))
    renderPage()

    fireEvent.click(await screen.findByRole('button', { name: '팔로우' }))

    expect(await screen.findByRole('button', { name: '팔로잉' })).not.toBeNull()
  })

  it('should show 팔로워 4명 when a member clicks 팔로우 on a channel with 3 followers', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, false, 3))
    renderPage()

    fireEvent.click(await screen.findByRole('button', { name: '팔로우' }))

    expect(await screen.findByText('팔로워 4명')).not.toBeNull()
  })

  it('should change the button back to 팔로우 when the member clicks 팔로잉', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, false, 4))
    fetchFollowStatusMock.mockResolvedValue({ following: true, notifying: true })
    renderPage()

    fireEvent.click(await screen.findByRole('button', { name: '팔로잉' }))
    confirmUnfollow()

    expect(await screen.findByRole('button', { name: '팔로우' })).not.toBeNull()
  })

  it('should show 팔로워 3명 when the member clicks 팔로잉 on a channel with 4 followers', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, false, 4))
    fetchFollowStatusMock.mockResolvedValue({ following: true, notifying: true })
    renderPage()

    fireEvent.click(await screen.findByRole('button', { name: '팔로잉' }))
    confirmUnfollow()

    expect(await screen.findByText('팔로워 3명')).not.toBeNull()
  })

  it('should send follow for channel 7 when a member clicks 팔로우', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, false, 3))
    renderPage()

    fireEvent.click(await screen.findByRole('button', { name: '팔로우' }))
    await screen.findByRole('button', { name: '팔로잉' })

    expect([followMock.mock.calls, unfollowMock.mock.calls]).toEqual([[[7]], []])
  })

  it('should send unfollow for channel 7 when the member clicks 팔로잉', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, false, 4))
    fetchFollowStatusMock.mockResolvedValue({ following: true, notifying: true })
    renderPage()

    fireEvent.click(await screen.findByRole('button', { name: '팔로잉' }))
    confirmUnfollow()
    await screen.findByRole('button', { name: '팔로우' })

    expect([unfollowMock.mock.calls, followMock.mock.calls]).toEqual([[[7]], []])
  })

  it('should show 팔로우 and 팔로워 3명 again when a member clicks 팔로우 and then 팔로잉 on a channel with 3 followers', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, false, 3))
    renderPage()

    fireEvent.click(await screen.findByRole('button', { name: '팔로우' }))
    fireEvent.click(await screen.findByRole('button', { name: '팔로잉' }))
    confirmUnfollow()
    await screen.findByRole('button', { name: '팔로우' })

    expect(screen.queryByText('팔로워 3명')).not.toBeNull()
  })

  it('should ask 팔로우 취소 안내 with the channel name when the member clicks 팔로잉', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, false, 4))
    fetchFollowStatusMock.mockResolvedValue({ following: true, notifying: true })
    renderPage()

    fireEvent.click(await screen.findByRole('button', { name: '팔로잉' }))

    const dialog = screen.getByRole('dialog', { name: '팔로우 취소 안내' })
    expect(dialog.textContent).toContain('하늘팔로우를 취소하시겠습니까?')
  })

  it('should keep following without sending unfollow when the member clicks 닫기 in 팔로우 취소 안내', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, false, 4))
    fetchFollowStatusMock.mockResolvedValue({ following: true, notifying: true })
    renderPage()

    fireEvent.click(await screen.findByRole('button', { name: '팔로잉' }))
    const close = within(screen.getByRole('dialog')).getAllByRole('button', { name: '닫기' }).find((button) => button.textContent === '닫기')
    fireEvent.click(close as HTMLElement)

    expect([screen.queryByRole('dialog'), unfollowMock.mock.calls.length, screen.queryByRole('button', { name: '팔로잉' }) !== null]).toEqual([
      null,
      0,
      true,
    ])
  })

  it('should show the notification bell next to 팔로잉 while the member follows the channel', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, false, 4))
    fetchFollowStatusMock.mockResolvedValue({ following: true, notifying: true })
    renderPage()

    await screen.findByRole('button', { name: '팔로잉' })

    expect(screen.queryByRole('button', { name: '방송 시작 알림' })).not.toBeNull()
  })

  it('should not show the notification bell before the member follows the channel', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, false, 3))
    renderPage()

    await screen.findByRole('button', { name: '팔로우' })

    expect(screen.queryByRole('button', { name: '방송 시작 알림' })).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: '팔로우' }))
    await screen.findByRole('button', { name: '방송 시작 알림', pressed: true })
  })

  it('should not show the follow button when the streamer opens their own channel', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, false, 3))
    fetchFollowStatusMock.mockRejectedValue(
      new ApiError(400, { code: 'CANNOT_FOLLOW_OWN_CHANNEL', message: '내 채널은 팔로우할 수 없습니다' }),
    )
    renderPage()
    await screen.findByText('오늘은 노래')
    await waitFor(() => expect(fetchFollowStatusMock).toHaveBeenCalled())
    await vi.advanceTimersByTimeAsync(0)

    expect(screen.queryByRole('button', { name: '팔로우' })).toBeNull()
  })

  it('should go to the login page when a visitor who is not logged in clicks 팔로우', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, false, 3))
    fetchFollowStatusMock.mockRejectedValue(new ApiError(401, { code: 'UNAUTHENTICATED', message: '로그인이 필요합니다' }))
    renderPage()

    fireEvent.click(await screen.findByRole('button', { name: '팔로우' }))

    expect(await screen.findByText('로그인 화면')).not.toBeNull()
  })

  it('should keep 팔로우 and the follower count when the follow request fails', async () => {
    fetchChannelMock.mockResolvedValue(channel(false, false, 3))
    followMock.mockRejectedValue(new ApiError(500, null))
    renderPage()

    fireEvent.click(await screen.findByRole('button', { name: '팔로우' }))
    await waitFor(() => expect(followMock).toHaveBeenCalled())
    await vi.advanceTimersByTimeAsync(0)

    expect([screen.queryByText('팔로워 3명'), screen.queryByRole('button', { name: '팔로우' })]).not.toContain(null)
  })

  it('should show 3명 시청 중 when the live channel has 3 viewers', async () => {
    fetchChannelMock.mockResolvedValue(channel(true, false, 0, 3))

    renderPage()

    expect(await screen.findByText('3명 시청 중')).not.toBeNull()
  })

  it('should show 5명 시청 중 after the next poll returns 5 viewers', async () => {
    fetchChannelMock.mockResolvedValueOnce(channel(true, false, 0, 3)).mockResolvedValue(channel(true, false, 0, 5))
    renderPage()
    await screen.findByText('3명 시청 중')

    await vi.advanceTimersByTimeAsync(LIVE_POLL_INTERVAL_MS)

    expect(await screen.findByText('5명 시청 중')).not.toBeNull()
  })

  it('should show 0명 시청 중 when the live channel has no viewer', async () => {
    fetchChannelMock.mockResolvedValue(channel(true, false, 0, 0))

    renderPage()

    expect(await screen.findByText('0명 시청 중')).not.toBeNull()
  })

  it('should stop showing 시청 중 when the broadcast ends while watching', async () => {
    fetchChannelMock.mockResolvedValueOnce(channel(true, false, 0, 3)).mockResolvedValue(channel(false))
    renderPage()
    await screen.findByText('3명 시청 중')

    await vi.advanceTimersByTimeAsync(LIVE_POLL_INTERVAL_MS)
    await screen.findByText('방송이 종료되었습니다')

    expect(screen.queryByText(/시청 중/)).toBeNull()
  })
})

describe('ChannelPage chat', () => {
  class ChatSocket extends EventTarget {
    static readonly OPEN = 1
    static instances: ChatSocket[] = []
    readyState = ChatSocket.OPEN
    close = vi.fn()
    send = vi.fn()
    readonly url: string

    constructor(url: string) {
      super()
      this.url = url
      ChatSocket.instances.push(this)
    }
  }

  beforeEach(() => {
    ChatSocket.instances = []
    vi.stubGlobal('WebSocket', ChatSocket)
    vi.stubGlobal('fetch', vi.fn(() => new Promise(() => {})))
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  // 두 채널을 모두 받아 둔 상태로 8번에서 시작한다
  function openChannel8() {
    fetchChannelMock.mockImplementation(async (id) => ({ ...channel(true), id }))
    const client = new QueryClient()
    client.setQueryData(['me'], { id: 31, email: 'member@example.com', nickname: '철수', role: 'MEMBER', profileImage: null })
    client.setQueryData(['points'], { balance: 10_000 })
    for (const id of [7, 8]) {
      client.setQueryData(['channel', id], { ...channel(true), id })
      client.setQueryData(['follow', id], { following: false, notifying: false })
    }
    const router = createMemoryRouter([{ path: '/channels/:channelId', element: <ChannelPage /> }], {
      initialEntries: ['/channels/8'],
    })
    render(
      <QueryClientProvider client={client}>
        <RouterProvider router={router} />
      </QueryClientProvider>,
    )
    return () => act(() => router.navigate('/channels/7'))
  }

  function receive(socket: ChatSocket, id: string, text: string) {
    const message = { type: 'CHAT', id, memberId: 32, nickname: '민수', text, badge: null, sentAt: 100 }
    act(() => {
      socket.dispatchEvent(new MessageEvent('message', { data: JSON.stringify(message) }))
    })
  }

  it('should show only the chat of the new channel when moving to a channel that is already cached', async () => {
    const moveToChannel7 = openChannel8()
    receive(ChatSocket.instances[0]!, '100-1', '8번 글')
    expect(screen.getByText('8번 글')).not.toBeNull()

    await moveToChannel7()
    receive(ChatSocket.instances[1]!, '100-2', '7번 글')

    expect(screen.getByText('7번 글')).not.toBeNull()
    expect(screen.queryByText('8번 글')).toBeNull()
  })

  it('should clear the unsent chat text when moving to another channel', async () => {
    const moveToChannel7 = openChannel8()
    fireEvent.change(screen.getByRole('textbox', { name: '채팅 입력' }), { target: { value: '쓰던 글' } })

    await moveToChannel7()

    expect(screen.getByRole('textbox', { name: '채팅 입력' })).toHaveProperty('value', '')
  })

  it('should close the donation popup in the chat when moving to another channel', async () => {
    const moveToChannel7 = openChannel8()
    fireEvent.click(screen.getByRole('button', { name: '후원하기' }))
    expect(screen.getByRole('dialog', { name: '후원하기' })).not.toBeNull()

    await moveToChannel7()

    expect(screen.queryByRole('dialog', { name: '후원하기' })).toBeNull()
  })

  it('should close the donation popup opened from the folded chat when moving to another cached channel', async () => {
    const moveToChannel7 = openChannel8()
    fireEvent.click(screen.getByRole('button', { name: '채팅 접기' }))
    fireEvent.click(screen.getByRole('button', { name: '후원하기' }))
    expect(screen.getByRole('dialog', { name: '후원하기' })).not.toBeNull()

    await moveToChannel7()

    expect(screen.queryByRole('dialog', { name: '후원하기' })).toBeNull()
  })

  it('should donate to the new channel when the popup is opened again from the folded chat after moving', async () => {
    const moveToChannel7 = openChannel8()
    fireEvent.click(screen.getByRole('button', { name: '채팅 접기' }))
    await moveToChannel7()

    fireEvent.click(screen.getByRole('button', { name: '후원하기' }))
    fireEvent.click(within(screen.getByRole('dialog', { name: '후원하기' })).getByRole('button', { name: '후원하기' }))

    await waitFor(() => expect(
      vi.mocked(fetch).mock.calls.map(([url]) => url).filter((url) => String(url).endsWith('/donations')),
    ).toEqual(['/api/channels/7/donations']))
  })

  it('should keep the same player when moving to another channel with the chat folded', async () => {
    const moveToChannel7 = openChannel8()
    fireEvent.click(screen.getByRole('button', { name: '채팅 접기' }))
    const video = document.querySelector('video')
    expect(video).not.toBeNull()

    await moveToChannel7()

    expect(document.querySelector('video')).toBe(video)
  })

  it('should close the old chat connection once and open the new one once when moving to another channel', async () => {
    const moveToChannel7 = openChannel8()

    await moveToChannel7()

    expect(ChatSocket.instances.map(({ url }) => new URL(url).searchParams.get('channelId'))).toEqual(['8', '7'])
    expect(ChatSocket.instances.map(({ close }) => close.mock.calls.length)).toEqual([1, 0])
  })

  it('should keep the chat folded when moving to another channel', async () => {
    const moveToChannel7 = openChannel8()
    fireEvent.click(screen.getByRole('button', { name: '채팅 접기' }))

    await moveToChannel7()

    expect(screen.queryByRole('complementary', { name: '채팅' })).toBeNull()
    expect(screen.getByRole('button', { name: '채팅 펼치기' })).not.toBeNull()
  })
})
