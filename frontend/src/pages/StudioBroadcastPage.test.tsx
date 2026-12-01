import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchMyChannel, updateTitle, type ChannelResponse } from '../api/channels.ts'
import { fetchMe } from '../api/members.ts'
import ChatPanel from '../components/ChatPanel.tsx'
import StudioBroadcastPage from './StudioBroadcastPage.tsx'

vi.mock('../api/channels.ts', () => ({ fetchMyChannel: vi.fn(), updateTitle: vi.fn() }))
vi.mock('../api/members.ts', () => ({ fetchMe: vi.fn() }))
// jsdom에는 MediaSource가 없다. 미리보기 플레이어는 이름만 남긴다
vi.mock('./LivePlayer.tsx', () => ({ HlsPlayer: ({ src }: { src: string }) => <p>재생 {src}</p> }))

const fetchMyChannelMock = vi.mocked(fetchMyChannel)
const updateTitleMock = vi.mocked(updateTitle)

const CHANNEL: ChannelResponse = {
  id: 7,
  name: '하늘',
  description: '',
  live: false,
  title: '하늘의 방송',
  demo: false,
  followerCount: 1234,
  viewerCount: 0,
}

class ChatSocket extends EventTarget {
  static readonly OPEN = 1
  static roomConnections: ChatSocket[] = []
  readyState = ChatSocket.OPEN
  studio = false
  private readonly url: string

  constructor(url: string) {
    super()
    this.url = url
    ChatSocket.roomConnections.push(this)
  }

  send(data: string) {
    const { text } = JSON.parse(data) as { text: string }
    const message = {
      type: 'CHAT',
      nickname: this.studio ? '하늘' : '시청자',
      badge: this.studio ? 'STREAMER' : null,
      text,
    }
    for (const connection of ChatSocket.roomConnections) {
      if (connection.url === this.url) {
        connection.dispatchEvent(new MessageEvent('message', { data: JSON.stringify(message) }))
      }
    }
  }

  close() {
    ChatSocket.roomConnections = ChatSocket.roomConnections.filter((connection) => connection !== this)
  }
}

function renderPage(withChannelChat = false) {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter>
        {withChannelChat && <ChatPanel channelId={CHANNEL.id} live onClose={vi.fn()} />}
        <StudioBroadcastPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  fetchMyChannelMock.mockReset().mockResolvedValue(CHANNEL)
  updateTitleMock.mockReset().mockResolvedValue({ ...CHANNEL, title: '새 제목' })
  vi.mocked(fetchMe).mockReset().mockResolvedValue({ id: 12, email: 'viewer@example.com', nickname: '시청자', role: 'MEMBER' })
  vi.stubGlobal('WebSocket', ChatSocket)
  vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(Response.json(null))))
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

describe('StudioBroadcastPage', () => {
  it('should guide to the streaming setup when offline', async () => {
    renderPage()

    expect((await screen.findByRole('link', { name: '스트리밍 설정 안내' })).getAttribute('href')).toBe('/studio/guide/obs')
  })

  it('should play my broadcast in the preview when live', async () => {
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, live: true })

    renderPage()

    expect(await screen.findByText('재생 /hls/live/7/index.m3u8')).not.toBeNull()
  })

  it('should save the broadcast title', async () => {
    renderPage()

    fireEvent.change(await screen.findByLabelText(/방송 제목/), { target: { value: '새 제목' } })
    fireEvent.click(screen.getByRole('button', { name: '저장' }))

    expect(await screen.findByText('저장했습니다')).not.toBeNull()
    expect(updateTitleMock).toHaveBeenCalledWith('새 제목')
  })

  it('should open the chat settings menu from the ⋮ button', async () => {
    renderPage()

    fireEvent.click(await screen.findByRole('button', { name: '채팅 설정' }))

    const items = within(screen.getByRole('menu', { name: '채팅 설정' })).getAllByRole('menuitem')
    expect(items.map((item) => item.textContent)).toEqual([
      '클린봇켜짐',
      '채팅 이용 권한모든 사용자',
      '이모티콘 모드사용 안 함',
      '저속 모드사용 안 함',
      '활동 제한 해제 요청0건',
      '주간 후원 랭킹노출',
    ])
  })

  it('should close the chat settings menu when clicking outside', async () => {
    renderPage()
    fireEvent.click(await screen.findByRole('button', { name: '채팅 설정' }))

    fireEvent.mouseDown(document.body)

    expect(screen.queryByRole('menu')).toBeNull()
  })

  it('should show the quick settings values in the chat settings menu', async () => {
    renderPage()
    fireEvent.click(await screen.findByRole('switch', { name: '이모티콘 모드' }))

    fireEvent.click(screen.getByRole('button', { name: '채팅 설정' }))

    expect(screen.getByRole('menuitem', { name: /이모티콘 모드/ }).textContent).toBe('이모티콘 모드사용')
  })

  it('should show the follower count only after turning on 정보 보기', async () => {
    renderPage()
    await screen.findByRole('switch', { name: '정보 보기' })
    expect(screen.queryByText('1,234')).toBeNull()

    fireEvent.click(screen.getByRole('switch', { name: '정보 보기' }))

    expect(screen.getByText('1,234')).not.toBeNull()
  })

  it('should display a viewer message from the channel page in the studio chat', async () => {
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, live: true })
    renderPage(true)
    const studioChat = within(await screen.findByRole('region', { name: '채팅' }))
    const channelChat = within(screen.getByRole('complementary', { name: '채팅' }))
    const input = await channelChat.findByRole('textbox', { name: '채팅 입력' })

    fireEvent.change(input, { target: { value: '방송에 인사' } })
    fireEvent.submit(input.closest('form')!)

    expect(studioChat.getByText('방송에 인사')).not.toBeNull()
  })

  it('should display a studio message with the streamer badge in the channel chat', async () => {
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, live: true })
    renderPage(true)
    const studioChat = within(await screen.findByRole('region', { name: '채팅' }))
    const channelChat = within(screen.getByRole('complementary', { name: '채팅' }))
    const input = studioChat.getByRole('textbox', { name: '채팅 입력' })
    ChatSocket.roomConnections[1]!.studio = true

    fireEvent.change(input, { target: { value: '스튜디오에서 인사' } })
    fireEvent.submit(input.closest('form')!)

    const row = channelChat.getByText('스튜디오에서 인사').closest('p')!
    expect(within(row).getByText('스트리머')).not.toBeNull()
  })

  it('should replace the previous total with a dash when the summary becomes null', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, live: true })
    const fetchSummary = vi.fn().mockResolvedValueOnce(Response.json({ count: 2, points: 600 }))
      .mockResolvedValue(Response.json(null))
    vi.stubGlobal('fetch', fetchSummary)
    renderPage()
    fireEvent.click(await screen.findByRole('switch', { name: '정보 보기' }))
    await screen.findByText('2건 · 600P')

    fetchMyChannelMock.mockResolvedValue(CHANNEL)
    await vi.advanceTimersByTimeAsync(5000)

    await waitFor(() => expect(screen.getByText('후원수').nextElementSibling?.textContent).toBe('-'))
  })

  it('should request the updated donation summary at 5 seconds and render the new total', async () => {
    vi.useFakeTimers()
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, live: true })
    const requestedAt: number[] = []
    const fetchSummary = vi.fn(() => {
      requestedAt.push(Date.now())
      return Promise.resolve(Response.json(requestedAt.length === 1 ? { count: 0, points: 0 } : { count: 1, points: 1000 }))
    })
    vi.stubGlobal('fetch', fetchSummary)
    renderPage()

    await act(() => vi.advanceTimersByTimeAsync(1))
    fireEvent.click(screen.getByRole('switch', { name: '정보 보기' }))
    await act(() => vi.advanceTimersByTimeAsync(1))
    expect(screen.getByText('후원수').nextElementSibling?.textContent).toBe('0건 · 0P')

    await act(() => vi.advanceTimersByTimeAsync(requestedAt[0] + 4999 - Date.now()))
    expect(fetchSummary).toHaveBeenCalledTimes(1)
    await act(() => vi.advanceTimersByTimeAsync(1))
    expect(fetchSummary).toHaveBeenCalledTimes(2)
    expect(fetchSummary).toHaveBeenLastCalledWith('/api/studio/broadcast/donation-summary', expect.any(Object))
    await act(() => vi.advanceTimersByTimeAsync(1))

    expect(screen.getByText('후원수').nextElementSibling?.textContent).toBe('1건 · 1,000P')
  })

  it('should mask the donation total when turning off information visibility', async () => {
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, live: true })
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(Response.json({ count: 1, points: 1000 })))
    renderPage()
    const visibility = await screen.findByRole('switch', { name: '정보 보기' })
    fireEvent.click(visibility)
    await screen.findByText('1건 · 1,000P')

    fireEvent.click(visibility)

    expect(screen.getByText('후원수').nextElementSibling?.textContent).toBe('•')
  })
})

describe('StudioChat', () => {
  it('should show the reconnecting notice in studio chat until the replacement socket opens', async () => {
    renderPage()
    const studioChat = within(await screen.findByRole('region', { name: '채팅' }))
    vi.useFakeTimers()
    vi.spyOn(Math, 'random').mockReturnValue(0)
    const disconnected = ChatSocket.roomConnections[0]!

    act(() => {
      disconnected.close()
      disconnected.dispatchEvent(new Event('close'))
    })
    expect(studioChat.getByRole('status').textContent).toBe('다시 연결하는 중…')

    act(() => { vi.advanceTimersByTime(1000) })
    expect(ChatSocket.roomConnections).toHaveLength(1)
    act(() => ChatSocket.roomConnections[0]!.dispatchEvent(new Event('open')))
    expect(studioChat.queryByText('다시 연결하는 중…')).toBeNull()
  })

  it('should show a viewer donation in the studio chat list', async () => {
    renderPage()
    const chat = await screen.findByRole('region', { name: '채팅' })

    act(() => ChatSocket.roomConnections[0]!.dispatchEvent(new MessageEvent('message', {
      data: JSON.stringify({ type: 'DONATION', nickname: '별빛', amount: 1000, text: '응원해요', badge: null, sentAt: 1 }),
    })))

    const row = within(chat).getByText('별빛님이 1,000P 후원').parentElement!
    expect(within(row).getByText('응원해요')).toBeTruthy()
  })
})
