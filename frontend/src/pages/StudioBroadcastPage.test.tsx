import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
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
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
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
})
