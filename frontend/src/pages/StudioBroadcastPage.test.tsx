import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter, Outlet, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchBroadcastStats } from '../api/broadcastStats.ts'
import { fetchCategories, updateCategory } from '../api/categories.ts'
import {
  deleteChannelImage,
  fetchMyChannel,
  saveReplaySetting,
  updateTags,
  updateTitle,
  uploadChannelImage,
  type ChannelResponse,
} from '../api/channels.ts'
import { restrictMember } from '../api/chatRestrictions.ts'
import { fetchChatSettings, updateAudience, updateSlowMode, type ChatSettings } from '../api/chatSettings.ts'
import { ApiError } from '../api/client.ts'
import { fetchMe, type MyInfoResponse } from '../api/members.ts'
import { createQueryClient } from '../api/queryClient.ts'
import ChatPanel from '../components/ChatPanel.tsx'
import { FakeEventSource } from '../components/fakeEventSource.ts'
import { ImageRejectedError, prepareChannelImage } from '../components/prepareChannelImage.ts'
import StudioLayout from '../layouts/StudioLayout.tsx'
import ChatSettingsSections from './ChatSettingsSections.tsx'
import StudioDashboardPage from './StudioDashboardPage.tsx'
import StudioBroadcastPage from './StudioBroadcastPage.tsx'

vi.mock('../api/broadcastStats.ts', () => ({ fetchBroadcastStats: vi.fn() }))
vi.mock('../api/chatSettings.ts', () => ({ fetchChatSettings: vi.fn(), updateAudience: vi.fn(), updateSlowMode: vi.fn() }))
vi.mock('../api/chatBannedWords.ts', () => ({
  fetchBannedWords: vi.fn(async () => []), addBannedWord: vi.fn(), deleteBannedWord: vi.fn(),
}))
vi.mock('../api/categories.ts', () => ({ fetchCategories: vi.fn(), updateCategory: vi.fn() }))
vi.mock('../api/channels.ts', () => ({
  saveReplaySetting: vi.fn(), fetchMyChannel: vi.fn(), updateTags: vi.fn(), updateTitle: vi.fn(), uploadChannelImage: vi.fn(), deleteChannelImage: vi.fn(),
}))
// 자르기는 prepareChannelImage.test.ts가 본다. 여기서는 잘린 결과를 정해 준다
vi.mock('../components/prepareChannelImage.ts', async (original) => ({
  ...(await original<typeof import('../components/prepareChannelImage.ts')>()),
  prepareChannelImage: vi.fn(),
}))
vi.mock('../api/chatRestrictions.ts', () => ({ restrictMember: vi.fn(() => new Promise(() => {})) }))
vi.mock('../api/members.ts', () => ({ fetchMe: vi.fn() }))
// jsdom에는 MediaSource가 없다. 미리보기 플레이어는 이름만 남긴다
vi.mock('./LivePlayer.tsx', () => ({ HlsPlayer: ({ src }: { src: string }) => <p>재생 {src}</p> }))

const statsMock = vi.mocked(fetchBroadcastStats)
const fetchMyChannelMock = vi.mocked(fetchMyChannel)
const updateTitleMock = vi.mocked(updateTitle)

const CHANNEL: ChannelResponse = {
  replaySetting: 'AUTO',
  id: 7,
  name: '하늘',
  description: '',
  live: false,
  title: '하늘의 방송',
  demo: false,
  followerCount: 1234,
  viewerCount: 0,
  category: null,
  tags: [],
  links: [],
  images: { profile: null, preview: null, banner: null },
}

const STREAMER: MyInfoResponse = { id: 12, email: 'studio@example.com', nickname: '하늘', role: 'STREAMER', profileImage: null }
const OTHER_STREAMER: MyInfoResponse = { id: 13, email: 'other@example.com', nickname: '다른회원', role: 'STREAMER', profileImage: null }
const OTHER_CHANNEL = { ...CHANNEL, id: 8, name: '다른회원', tags: ['다른태그'] }

const CATEGORIES = [
  { id: 1, name: '리그 오브 레전드' },
  { id: 2, name: '배틀그라운드' },
  { id: 27, name: 'VRChat' },
]

class ChatSocket extends EventTarget {
  static readonly OPEN = 1
  static roomConnections: ChatSocket[] = []
  readyState = ChatSocket.OPEN
  studio = false
  readonly url: string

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

function renderPage(withChannelChat = false, client = new QueryClient(), member = STREAMER) {
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        {withChannelChat && <ChatPanel channelId={CHANNEL.id} live onClose={vi.fn()} />}
        <Routes>
          <Route element={<Outlet context={member} />}>
            <Route index element={<StudioBroadcastPage />} />
            <Route path="studio/broadcast/alerts" element={<p>알림 화면</p>} />
          </Route>
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

function openWithTags(tags: string[]) {
  const response = { ...CHANNEL, tags }
  fetchMyChannelMock.mockResolvedValue(response)
  renderPage()
}

async function enterTag(value: string) {
  const input = await screen.findByLabelText('태그 (최대 5개)')
  fireEvent.change(input, { target: { value } })
  return input
}

function addTagButton() {
  return screen.getByRole('button', { name: '추가' })
}

const CROPPED = new Blob(['cropped'], { type: 'image/jpeg' })

function withPreview(preview: string | null): ChannelResponse {
  return { ...CHANNEL, images: { profile: 'face', preview, banner: null } }
}

// 미리보기 이미지 한 칸(그림·버튼·이유)
function previewBox() {
  return screen.findByRole('group', { name: '미리보기 이미지' })
}

function pickFile(box: HTMLElement) {
  fireEvent.change(box.querySelector('input[type="file"]') as HTMLInputElement, {
    target: { files: [new File(['x'], 'a.jpg', { type: 'image/jpeg' })] },
  })
}

function shownImage(box: HTMLElement) {
  return box.querySelector('img')?.getAttribute('src') ?? null
}

function buttonsIn(box: HTMLElement) {
  return within(box).getAllByRole('button').map((element) => element.textContent)
}

function press(box: HTMLElement, name: string) {
  fireEvent.click(within(box).getByRole('button', { name }))
}

function pendingChannel() {
  let resolve!: (channel: ChannelResponse) => void
  const promise = new Promise<ChannelResponse>((done) => { resolve = done })
  return { promise, resolve }
}

beforeEach(() => {
  let saved = DEFAULT_SETTINGS
  fetchSettings.mockReset().mockImplementation(async () => saved)
  saveAudience.mockReset().mockImplementation(async audience => (saved = { ...saved, audience }))
  saveMode.mockReset().mockImplementation(async mode => (saved = { ...saved, ...mode }))
  statsMock.mockReset().mockResolvedValue(null)
  fetchMyChannelMock.mockReset().mockResolvedValue(CHANNEL)
  vi.mocked(updateTags).mockReset()
  vi.mocked(uploadChannelImage).mockReset()
  vi.mocked(deleteChannelImage).mockReset()
  vi.mocked(prepareChannelImage).mockReset().mockResolvedValue(CROPPED)
  URL.createObjectURL = vi.fn(() => 'blob:cropped')
  URL.revokeObjectURL = vi.fn()
  updateTitleMock.mockReset().mockResolvedValue({ ...CHANNEL, title: '새 제목' })
  vi.mocked(fetchCategories).mockReset().mockResolvedValue(CATEGORIES)
  vi.mocked(updateCategory).mockReset()
  vi.mocked(fetchMe).mockReset().mockResolvedValue({ id: 12, email: 'viewer@example.com', nickname: '시청자', role: 'MEMBER', profileImage: null })
  vi.stubGlobal('WebSocket', ChatSocket)
  vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(Response.json(null))))
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

const DEFAULT_SETTINGS: ChatSettings = { audience: 'ALL', slowModeEnabled: false, slowModeSeconds: 5 }
const fetchSettings = vi.mocked(fetchChatSettings)
const saveAudience = vi.mocked(updateAudience)
const saveMode = vi.mocked(updateSlowMode)

function renderControls() {
  const client = new QueryClient()
  renderPage(false, client)
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <Routes>
          <Route element={<Outlet context={STREAMER} />}>
            <Route index element={<><StudioDashboardPage /><section aria-label="설정 칸"><ChatSettingsSections /></section></>} />
          </Route>
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

const settingsPanel = () => within(screen.getByRole('region', { name: '설정 칸' }))
const quickPanel = () => within(screen.getByRole('region', { name: '빠른 설정' }))

function openMenu() {
  if (!screen.queryByRole('menu', { name: '채팅 설정' })) {
    fireEvent.click(screen.getByRole('button', { name: '채팅 설정' }))
  }
  return within(screen.getByRole('menu', { name: '채팅 설정' }))
}

async function editControls(source: 'settings' | 'quick' | 'menu') {
  renderControls()
  await screen.findByRole('combobox', { name: '참여 범위' })
  const panel = source === 'quick' ? quickPanel() : settingsPanel()
  if (source === 'menu') {
    fireEvent.click(openMenu().getByRole('menuitem', { name: /참여 범위/ }))
    fireEvent.click(openMenu().getByText('팔로워 전용'))
  } else if (source === 'quick') {
    fireEvent.change(panel.getByLabelText('참여 범위'), { target: { value: 'FOLLOWERS' } })
  } else {
    fireEvent.click(panel.getByRole('radio', { name: '팔로워 전용' }))
  }
  await waitFor(() => expect(saveAudience).toHaveBeenCalledExactlyOnceWith('FOLLOWERS'))
  await waitFor(() => expect(settingsPanel().getByRole('radio', { name: '팔로워 전용', checked: true })).toBeTruthy())
  expect(quickPanel().getByLabelText('참여 범위')).toHaveProperty('value', 'FOLLOWERS')
  expect(openMenu().getByRole('menuitem', { name: /참여 범위/ }).textContent).toContain('팔로워 전용')
  if (source === 'menu') {
    fireEvent.click(openMenu().getByRole('menuitem', { name: /저속 모드/ }))
  }
  const controls = source === 'menu' ? openMenu() : panel
  const select = controls.getByRole('combobox', { name: '저속 모드 간격' })
  expect(within(select).getAllByRole('option').map(o => o.textContent)).toEqual(['3초', '5초', '10초', '30초', '60초'])
  fireEvent.change(select, { target: { value: '10' } })
  await waitFor(() => expect(saveMode).toHaveBeenCalledExactlyOnceWith({ slowModeEnabled: false, slowModeSeconds: 10 }))
  await waitFor(() => expect(quickPanel().getByLabelText('저속 모드 간격')).toHaveProperty('value', '10'))
  fireEvent.click(controls.getByRole('switch', { name: '저속 모드' }))
  await waitFor(() => expect(saveMode).toHaveBeenLastCalledWith({ slowModeEnabled: true, slowModeSeconds: 10 }))
  for (const target of [quickPanel(), settingsPanel()]) {
    await waitFor(() => expect(target.getByRole('switch', { name: '저속 모드', checked: true })).toBeTruthy())
    expect(target.getByLabelText('저속 모드 간격')).toHaveProperty('value', '10')
  }
  if (source === 'menu') fireEvent.click(openMenu().getByRole('button', { name: '뒤로' }))
  expect(openMenu().getByRole('menuitem', { name: /저속 모드/ }).textContent).toBe('저속 모드사용 · 10초')
}

describe('ChatSettingsSections', () => {
  it('should save audience switch and interval immediately when edited in settings and reflect them in both broadcast controls', async () => {
    await editControls('settings')
  })
})

describe('QuickSettings', () => {
  it('should save audience switch and interval immediately when edited in quick settings and reflect them in menu and settings', async () => {
    await editControls('quick')
  })
})

describe('ChatMenu', () => {
  it('should save audience switch and interval inside the menu when edited and reflect them in quick settings and settings', async () => {
    await editControls('menu')
  })
})

describe('StudioDashboardPage', () => {
  it('should offer 금칙어 설정 and hide unsupported settings when showing the dashboard and all three settings controls', async () => {
    renderControls()
    await screen.findByRole('combobox', { name: '참여 범위' })
    expect(screen.getByRole('link', { name: '채팅 설정' })).toBeTruthy()
    expect(screen.getByRole('link', { name: '금칙어 설정' })).toBeTruthy()
    expect(screen.getByRole('heading', { name: '공지사항' })).toBeTruthy()
    expect(document.body.textContent).not.toContain('기념일')
    expect(settingsPanel().getByRole('radiogroup', { name: '참여 범위' })).toBeTruthy()
    expect(openMenu().getByRole('menuitem', { name: /저속 모드/ })).toBeTruthy()
    expect(document.body.textContent).not.toMatch(/본인인증|이모티콘 모드|첫 채팅 하이라이트|채팅 규칙|운영자|채팅 이용 권한/)
    fireEvent.click(openMenu().getByRole('menuitem', { name: /참여 범위/ }))
    expect(openMenu().getByText('팔로워 전용')).toBeTruthy()
    expect(document.body.textContent).not.toMatch(/운영자/)
  })
})

describe('useChatSettings', () => {
  function settingsPage(client: QueryClient, member: MyInfoResponse, path = '/') {
    return (
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={[path]}>
          <Routes>
            <Route element={<Outlet context={member} />}>
              <Route index element={<ChatSettingsSections />} />
            </Route>
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>
    )
  }

  it('should scroll to chat settings after the controls load from the channel shortcut', async () => {
    render(settingsPage(new QueryClient(), STREAMER, '/#chat-settings'))
    const section = screen.getByRole('region', { name: '채팅 설정' })
    section.scrollIntoView = vi.fn()
    await screen.findByRole('radio', { name: '팔로워 전용' })
    await waitFor(() => expect(section.scrollIntoView).toHaveBeenCalledWith({ block: 'center' }))
  })

  async function startAudienceSave() {
    const client = new QueryClient()
    let finish!: (settings: ChatSettings) => void
    let fail!: (error: ApiError) => void
    saveAudience.mockReturnValueOnce(new Promise((resolve, reject) => {
      finish = resolve
      fail = reject
    }))
    const page = render(settingsPage(client, STREAMER))
    fireEvent.click(await screen.findByRole('radio', { name: '팔로워 전용' }))
    await waitFor(() => expect(saveAudience).toHaveBeenCalledExactlyOnceWith('FOLLOWERS'))
    return { client, page, finish, fail }
  }

  it('should keep the new member settings when the previous member save completes after a member switch', async () => {
    const { client, page, finish } = await startAudienceSave()
    page.rerender(settingsPage(client, OTHER_STREAMER))
    await screen.findByRole('radio', { name: '모든 시청자', checked: true })
    await act(async () => finish({ ...DEFAULT_SETTINGS, audience: 'FOLLOWERS' }))
    await waitFor(() => expect(client.isMutating()).toBe(0))
    expect(client.getQueryData(['chatSettings', OTHER_STREAMER.id])).toEqual(DEFAULT_SETTINGS)
    expect(client.getQueryData(['chatSettings', STREAMER.id])).toEqual({ ...DEFAULT_SETTINGS, audience: 'FOLLOWERS' })
  })

  it('should prevent overlapping saves when navigating from settings to broadcast during a pending save', async () => {
    const { client, page, finish } = await startAudienceSave()
    const committed = { ...DEFAULT_SETTINGS, audience: 'FOLLOWERS' } as const
    fetchSettings.mockResolvedValue(committed)
    page.unmount()
    renderPage(false, client)
    const interval = await screen.findByLabelText('저속 모드 간격')
    await waitFor(() => expect(quickPanel().getByLabelText('참여 범위')).toHaveProperty('value', 'FOLLOWERS'))
    expect(interval).toHaveProperty('disabled', true)
    await act(async () => finish(committed))
    await waitFor(() => expect(interval).toHaveProperty('disabled', false))
    saveMode.mockResolvedValueOnce({ ...committed, slowModeSeconds: 10 })
    fireEvent.change(interval, { target: { value: '10' } })
    await waitFor(() => expect(interval).toHaveProperty('value', '10'))
    expect(saveMode).toHaveBeenCalledExactlyOnceWith({ slowModeEnabled: false, slowModeSeconds: 10 })
    expect(quickPanel().getByLabelText('참여 범위')).toHaveProperty('value', 'FOLLOWERS')
  })

  it('should show the failure and retain the prior value when saving fails after navigating to broadcast', async () => {
    const { client, page, fail } = await startAudienceSave()
    page.unmount()
    renderPage(false, client)
    const audience = await screen.findByLabelText('참여 범위')
    expect(audience).toHaveProperty('disabled', true)
    await act(async () => fail(new ApiError(503, { message: '범위 저장 실패' })))
    await waitFor(() => expect(audience).toHaveProperty('disabled', false))
    expect(audience).toHaveProperty('value', 'ALL')
    expect(quickPanel().queryByText('범위 저장 실패')).toBeTruthy()
    fireEvent.change(audience, { target: { value: 'FOLLOWERS' } })
    await waitFor(() => expect(audience).toHaveProperty('value', 'FOLLOWERS'))
    expect(quickPanel().queryByText('범위 저장 실패')).toBeNull()
  })

  it('should restore prior values and show the reason when saving fails in any of the three controls', async () => {
    renderControls()
    await screen.findByRole('combobox', { name: '참여 범위' })
    const failure = (message: string) => new ApiError(503, { message })
    saveAudience.mockRejectedValueOnce(failure('범위 저장 실패'))
    fireEvent.click(settingsPanel().getByRole('radio', { name: '팔로워 전용' }))
    expect(await settingsPanel().findByText('범위 저장 실패')).toBeTruthy()
    expect(settingsPanel().getByRole('radio', { name: '모든 시청자', checked: true })).toBeTruthy()
    saveMode.mockRejectedValueOnce(failure('간격 저장 실패'))
    fireEvent.change(quickPanel().getByLabelText('저속 모드 간격'), { target: { value: '30' } })
    expect(await quickPanel().findByText('간격 저장 실패')).toBeTruthy()
    expect(quickPanel().getByLabelText('저속 모드 간격')).toHaveProperty('value', '5')
    saveMode.mockRejectedValueOnce(failure('저속 모드 저장 실패'))
    fireEvent.click(openMenu().getByRole('menuitem', { name: /저속 모드/ }))
    fireEvent.click(openMenu().getByRole('switch', { name: '저속 모드' }))
    expect(await openMenu().findByText('저속 모드 저장 실패')).toBeTruthy()
    expect(openMenu().getByRole('switch', { name: '저속 모드', checked: false })).toBeTruthy()
  })

  it('should keep settings separate when another member signs in', async () => {
    const client = new QueryClient()
    fetchSettings.mockResolvedValueOnce({ ...DEFAULT_SETTINGS, audience: 'FOLLOWERS' })
    const first = renderPage(false, client)
    expect(await screen.findByLabelText('참여 범위')).toHaveProperty('value', 'FOLLOWERS')
    first.unmount()
    let finish!: (settings: ChatSettings) => void
    fetchSettings.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    renderPage(false, client, OTHER_STREAMER)
    await waitFor(() => expect(fetchSettings).toHaveBeenCalledTimes(2))
    expect(screen.queryByLabelText('참여 범위')).toBeNull()
    await act(async () => finish(DEFAULT_SETTINGS))
    expect(await screen.findByLabelText('참여 범위')).toHaveProperty('value', 'ALL')
  })
})

describe('BroadcastTags', () => {
  it("should wait for the current member channel when another member's channel is cached and the current query is deferred", async () => {
    const client = new QueryClient()
    fetchMyChannelMock.mockResolvedValueOnce({ ...CHANNEL, tags: ['이전태그'] })
    const firstView = renderPage(false, client)
    await screen.findByRole('button', { name: '이전태그 태그 삭제' })
    firstView.unmount()

    const load = pendingChannel()
    fetchMyChannelMock.mockReturnValueOnce(load.promise)
    renderPage(false, client, OTHER_STREAMER)
    await waitFor(() => expect(fetchMyChannelMock).toHaveBeenCalledTimes(2))

    expect(screen.queryByLabelText('태그 (최대 5개)')).toBeNull()
    await act(async () => load.resolve(OTHER_CHANNEL))
    expect(await screen.findByRole('button', { name: '다른태그 태그 삭제' })).not.toBeNull()
  })

  it("should keep the current member's tags when a previous member's save resolves after switching members", async () => {
    const client = new QueryClient()
    const save = pendingChannel()
    const update = vi.mocked(updateTags).mockReturnValueOnce(save.promise)
    fetchMyChannelMock.mockResolvedValueOnce({ ...CHANNEL, tags: ['이전태그'] })
    const firstView = renderPage(false, client)
    await enterTag('새태그')
    fireEvent.click(addTagButton())
    await waitFor(() => expect(update).toHaveBeenCalledExactlyOnceWith(['이전태그', '새태그']))
    firstView.unmount()

    fetchMyChannelMock.mockResolvedValueOnce(OTHER_CHANNEL)
    renderPage(false, client, OTHER_STREAMER)
    await screen.findByRole('button', { name: '다른태그 태그 삭제' })

    await act(async () => save.resolve({ ...CHANNEL, tags: ['이전태그', '새태그'] }))
    await waitFor(() => expect(client.isMutating()).toBe(0))

    const tags = within(screen.getByRole('list', { name: '방송 태그' }))
    expect(tags.getAllByRole('listitem').map((item) => item.textContent)).toEqual(['다른태그'])
  })
})

describe('StudioBroadcastPage', () => {
  it('should show the cropped preview without uploading and return to the saved one when 취소 is clicked', async () => {
    fetchMyChannelMock.mockResolvedValue(withPreview('old'))
    renderPage()
    const box = await previewBox()
    expect(shownImage(box)).toBe('/images/old.jpg')
    expect(buttonsIn(box)).toEqual(['이미지 수정', '삭제'])

    pickFile(box)
    await waitFor(() => expect(shownImage(box)).toBe('blob:cropped'))
    expect(vi.mocked(prepareChannelImage).mock.calls.map((call) => call[1])).toEqual(['preview'])
    expect(buttonsIn(box)).toEqual(['저장', '취소'])
    press(box, '취소')

    expect(shownImage(box)).toBe('/images/old.jpg')
    expect(buttonsIn(box)).toEqual(['이미지 수정', '삭제'])
    expect(uploadChannelImage).not.toHaveBeenCalled()
  })

  it('should show the saved preview with 이미지 수정 and 삭제 when the picked file is saved', async () => {
    fetchMyChannelMock.mockResolvedValue(withPreview(null))
    vi.mocked(uploadChannelImage).mockImplementation(async () => {
      fetchMyChannelMock.mockResolvedValue(withPreview('new'))
      return withPreview('new')
    })
    renderPage()
    const box = await previewBox()
    expect(buttonsIn(box)).toEqual(['이미지 추가'])
    pickFile(box)
    await waitFor(() => expect(shownImage(box)).toBe('blob:cropped'))

    press(box, '저장')

    await waitFor(() => expect(shownImage(box)).toBe('/images/new.jpg'))
    expect(vi.mocked(uploadChannelImage).mock.calls).toEqual([['preview', CROPPED]])
    expect(buttonsIn(box)).toEqual(['이미지 수정', '삭제'])
  })

  it('should show the default picture with only 이미지 추가 when the preview is deleted', async () => {
    fetchMyChannelMock.mockResolvedValue(withPreview('old'))
    vi.mocked(deleteChannelImage).mockImplementation(async () => {
      fetchMyChannelMock.mockResolvedValue(withPreview(null))
      return withPreview(null)
    })
    renderPage()
    const box = await previewBox()
    expect(shownImage(box)).toBe('/images/old.jpg')

    press(box, '삭제')

    await waitFor(() => expect(shownImage(box)).toBeNull())
    expect(within(box).getByRole('img', { name: '기본 미리보기 이미지' })).not.toBeNull()
    expect(vi.mocked(deleteChannelImage).mock.calls).toEqual([['preview']])
    expect(buttonsIn(box)).toEqual(['이미지 추가'])
  })

  it('should keep the new preview when a channel lookup sent before saving answers with the old one afterwards', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    fetchMyChannelMock.mockResolvedValue(withPreview('old'))
    vi.mocked(uploadChannelImage).mockResolvedValue(withPreview('new'))
    renderPage()
    const box = await previewBox()
    pickFile(box)
    await waitFor(() => expect(shownImage(box)).toBe('blob:cropped'))
    // 5초마다 하는 재조회가 저장 전에 떠나 아직 답이 없다. 저장한 뒤의 재조회도 답을 미뤄 화면을 가리지 않게 한다
    const oldLookup = pendingChannel()
    fetchMyChannelMock.mockReset().mockReturnValueOnce(oldLookup.promise).mockReturnValue(new Promise(() => {}))
    await act(async () => { await vi.advanceTimersByTimeAsync(5000) })
    expect(fetchMyChannelMock).toHaveBeenCalledTimes(1)

    press(box, '저장')
    await waitFor(() => expect(shownImage(box)).toBe('/images/new.jpg'))
    await act(async () => {
      oldLookup.resolve(withPreview('old'))
      await vi.advanceTimersByTimeAsync(100)
    })

    expect(shownImage(box)).toBe('/images/new.jpg')
  })

  it('should show why the picked preview was refused and keep the saved one', async () => {
    fetchMyChannelMock.mockResolvedValue(withPreview('old'))
    vi.mocked(prepareChannelImage).mockRejectedValue(
      new ImageRejectedError('이미지가 너무 작습니다. 320×180 이상의 이미지를 골라 주세요'),
    )
    renderPage()
    const box = await previewBox()

    pickFile(box)

    expect((await within(box).findByRole('alert')).textContent).toBe(
      '이미지가 너무 작습니다. 320×180 이상의 이미지를 골라 주세요',
    )
    expect(shownImage(box)).toBe('/images/old.jpg')
    expect(uploadChannelImage).not.toHaveBeenCalled()
  })

  it('should keep the picked preview with 저장 and 취소 when the 5-second channel lookup and its three retries all fail after the file is picked', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    fetchMyChannelMock.mockResolvedValue(withPreview('old'))
    const client = new QueryClient()
    renderPage(false, client)
    const box = await previewBox()
    pickFile(box)
    await waitFor(() => expect(shownImage(box)).toBe('blob:cropped'))
    fetchMyChannelMock.mockReset().mockRejectedValue(new Error('server down'))

    // 5초 뒤의 재조회와 1·2·4초 간격의 재시도 세 번
    await act(async () => { await vi.advanceTimersByTimeAsync(12_500) })

    expect(fetchMyChannelMock).toHaveBeenCalledTimes(4)
    expect(client.getQueryState(['myChannel', STREAMER.id])?.status).toBe('error')
    // 화면이 새로 만들어졌으면 앞에서 찾은 칸은 문서에 없다
    expect(document.body.contains(box)).toBe(true)
    expect(shownImage(box)).toBe('blob:cropped')
    expect(buttonsIn(box)).toEqual(['저장', '취소'])
  })

  it('should show saved tag chips in registration order when the studio opens', async () => {
    openWithTags(['롤', '랭크'])

    const list = await screen.findByRole('list', { name: '방송 태그' })
    expect(within(list).getAllByRole('listitem').map((item) => item.textContent)).toEqual(['롤', '랭크'])
  })

  it('should save the appended list with Enter and show the tags returned by the server', async () => {
    openWithTags(['롤'])
    const response = { ...CHANNEL, tags: ['롤', 'Rank'] }
    vi.mocked(updateTags).mockResolvedValue(response)

    const input = await enterTag('랭크')
    fireEvent.keyDown(input, { key: 'Enter' })

    const chip = await screen.findByRole('button', { name: 'Rank 태그 삭제' })
    expect(vi.mocked(updateTags)).toHaveBeenCalledExactlyOnceWith(['롤', '랭크'])
    expect(chip).not.toBeNull()
  })

  it('should save the remaining list when removing a tag', async () => {
    openWithTags(['롤', '랭크'])
    const response = { ...CHANNEL, tags: ['랭크'] }
    vi.mocked(updateTags).mockResolvedValue(response)

    fireEvent.click(await screen.findByRole('button', { name: '롤 태그 삭제' }))

    await waitFor(() => expect(screen.queryByRole('button', { name: '롤 태그 삭제' })).toBeNull())
    expect(vi.mocked(updateTags)).toHaveBeenCalledExactlyOnceWith(['랭크'])
  })

  it('should disable the tag input and add button when there are five tags', async () => {
    openWithTags(['롤', '랭크', '솔로', '게임', '방송'])

    const input = await enterTag('추가')
    expect([(input as HTMLInputElement).disabled, (addTagButton() as HTMLButtonElement).disabled])
      .toEqual([true, true])
  })

  it('should not send a tag update when the input contains a space', async () => {
    openWithTags([])
    await enterTag('롤 랭크')

    fireEvent.click(addTagButton())

    expect(vi.mocked(updateTags)).not.toHaveBeenCalled()
  })

  it('should show the field error when a tag contains a space', async () => {
    openWithTags([])
    await enterTag('롤 랭크')

    fireEvent.click(addTagButton())

    const error = await screen.findByText('태그는 공백·특수문자 없이 15자까지 입력할 수 있습니다')
    expect(error).not.toBeNull()
  })

  it('should show the duplicate error when a tag differs only by case', async () => {
    openWithTags(['LoL'])
    await enterTag('lol')

    fireEvent.click(addTagButton())

    expect(await screen.findByText('같은 태그가 있습니다')).not.toBeNull()
  })

  it('should keep the previous chips when the tag update is rejected', async () => {
    openWithTags(['롤'])
    vi.mocked(updateTags).mockRejectedValue(new ApiError(400, { message: '태그 저장 오류' }))
    await enterTag('랭크')

    fireEvent.click(addTagButton())

    await screen.findByText('태그 저장 오류')
    const list = within(screen.getByRole('list', { name: '방송 태그' }))
    expect(list.getAllByRole('listitem').map((item) => item.textContent)).toEqual(['롤'])
  })

  it('should show the server message under the tag field when an update is rejected', async () => {
    openWithTags(['롤'])
    vi.mocked(updateTags).mockRejectedValue(new ApiError(400, { message: '태그 저장 오류' }))
    const input = await enterTag('랭크')

    fireEvent.click(addTagButton())

    const error = await screen.findByText('태그 저장 오류')
    expect(input.getAttribute('aria-describedby')).toBe(error.id)
  })

  it('should save a valid tag when the add button is clicked', async () => {
    openWithTags([])
    const response = { ...CHANNEL, tags: ['솔로'] }
    vi.mocked(updateTags).mockResolvedValue(response)
    await enterTag('솔로')

    fireEvent.click(addTagButton())

    expect(await screen.findByRole('button', { name: '솔로 태그 삭제' })).not.toBeNull()
    expect(vi.mocked(updateTags)).toHaveBeenCalledExactlyOnceWith(['솔로'])
  })

  it('should filter categories by substring, save the chosen category and show it after reload', async () => {
    let saved = { ...CHANNEL, category: null as (typeof CATEGORIES)[number] | null }
    fetchMyChannelMock.mockImplementation(async () => saved)
    vi.mocked(updateCategory).mockImplementation(async (id) => {
      saved = { ...saved, category: CATEGORIES.find((category) => category.id === id) ?? null }
      return saved
    })
    renderPage()
    fireEvent.change(await screen.findByLabelText('카테고리'), { target: { value: '리그' } })

    fireEvent.click(await screen.findByRole('button', { name: '리그 오브 레전드' }))

    expect(await screen.findByDisplayValue('리그 오브 레전드')).not.toBeNull()
    expect(updateCategory).toHaveBeenCalledExactlyOnceWith(1)
    cleanup()
    renderPage()
    expect(await screen.findByDisplayValue('리그 오브 레전드')).not.toBeNull()
  })

  it('should list all categories in display order for empty input and ignore letter case when filtering', async () => {
    renderPage()
    const field = await screen.findByLabelText('카테고리')
    fireEvent.focus(field)
    await screen.findByRole('button', { name: 'VRChat' })
    const names = /^(리그 오브 레전드|배틀그라운드|VRChat)$/
    expect(screen.getAllByRole('button', { name: names }).map((button) => button.textContent))
      .toEqual(['리그 오브 레전드', '배틀그라운드', 'VRChat'])

    fireEvent.change(field, { target: { value: 'chat' } })

    expect(screen.getAllByRole('button', { name: names }).map((button) => button.textContent)).toEqual(['VRChat'])
    expect(fetchCategories).toHaveBeenCalledTimes(1)
  })

  it('should clear the category on X and show an empty field', async () => {
    const selected = { ...CHANNEL, category: CATEGORIES[0] }
    const cleared = { ...CHANNEL, category: null }
    fetchMyChannelMock.mockResolvedValue(selected)
    vi.mocked(updateCategory).mockImplementation(async () => {
      fetchMyChannelMock.mockResolvedValue(cleared)
      return cleared
    })
    renderPage()
    expect(await screen.findByDisplayValue('리그 오브 레전드')).not.toBeNull()

    fireEvent.click(screen.getByRole('button', { name: '카테고리 지우기' }))

    await waitFor(() => expect((screen.getByLabelText('카테고리') as HTMLInputElement).value).toBe(''))
    expect(updateCategory).toHaveBeenCalledExactlyOnceWith(null)
  })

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

  it('should show only supported settings with current values when opening the chat menu', async () => {
    renderPage()
    await screen.findByLabelText('참여 범위')

    fireEvent.click(await screen.findByRole('button', { name: '채팅 설정' }))

    const items = within(screen.getByRole('menu', { name: '채팅 설정' })).getAllByRole('menuitem')
    expect(items.map((item) => item.textContent)).toEqual([
      '참여 범위모든 시청자',
      '저속 모드사용 안 함 · 5초',
    ])
  })

  it('should close the chat settings menu when clicking outside', async () => {
    renderPage()
    fireEvent.click(await screen.findByRole('button', { name: '채팅 설정' }))

    fireEvent.mouseDown(document.body)

    expect(screen.queryByRole('menu')).toBeNull()
  })

  it('should show the saved interval in the menu when quick settings enable slow mode', async () => {
    renderPage()
    fireEvent.click(await screen.findByRole('switch', { name: '저속 모드' }))
    await waitFor(() => expect(saveMode).toHaveBeenCalledExactlyOnceWith({ slowModeEnabled: true, slowModeSeconds: 5 }))

    fireEvent.click(screen.getByRole('button', { name: '채팅 설정' }))

    expect(screen.queryByRole('menuitem', { name: /이모티콘 모드/ })).toBeNull()
    expect(screen.getByRole('menuitem', { name: /저속 모드/ }).textContent).toBe('저속 모드사용 · 5초')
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

  it('should refresh visible metrics after five seconds and update elapsed time every second with FPS unavailable', async () => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-12-04T05:00:01Z'))
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, live: true })
    const requestedAt: number[] = []
    const initial = {
      startedAt: '2026-12-04T05:00:00Z', width: 1280, height: 720, bitrateKbps: 2000,
      viewers: 3, peakViewers: 4, averageViewers: 2, chatParticipants: 0,
    }
    statsMock.mockImplementation(async () => {
      requestedAt.push(Date.now())
      return requestedAt.length === 1 ? initial : {
        ...initial, width: 1920, height: 1080, bitrateKbps: 3000,
        viewers: 5, peakViewers: 7, averageViewers: 4, chatParticipants: 2,
      }
    })
    renderPage()
    await act(() => vi.advanceTimersByTimeAsync(1))
    expect(screen.getByText('동시 시청자').nextElementSibling?.textContent).toBe('•')
    fireEvent.click(screen.getByRole('switch', { name: '정보 보기' }))
    await act(() => vi.advanceTimersByTimeAsync(1))
    const cell = (label: string) => screen.getByText(label, { exact: true }).nextElementSibling?.textContent

    expect(cell('방송 시간')).toBe('00:00:01')
    await act(() => vi.advanceTimersByTimeAsync(1000))
    expect(cell('방송 시간')).toBe('00:00:02')
    expect(cell('채팅 참여자')).toBe('0')
    await act(() => vi.advanceTimersByTimeAsync(requestedAt[0] + 4999 - Date.now()))
    expect(statsMock).toHaveBeenCalledTimes(1)
    expect(cell('동시 시청자')).toBe('3')
    await act(() => vi.advanceTimersByTimeAsync(1))
    expect(statsMock).toHaveBeenCalledTimes(2)
    await act(() => vi.advanceTimersByTimeAsync(1))

    expect(cell('방송 시간')).toBe('00:00:06')
    expect(cell('해상도')).toBe('1920×1080')
    expect(cell('비트레이트')).toBe('3,000 kbps')
    expect(cell('동시 시청자')).toBe('5')
    expect(cell('최고 동시 시청자')).toBe('7')
    expect(cell('평균 동시 시청자')).toBe('4')
    expect(cell('채팅 참여자')).toBe('2')
    expect(cell('FPS')).toBe('-')
  })

  it('should replace the last broadcast metrics with dashes when the stats endpoint returns null', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, live: true })
    statsMock.mockResolvedValueOnce({
      startedAt: '2026-12-04T05:00:00Z', width: 1280, height: 720, bitrateKbps: 2000,
      viewers: 3, peakViewers: 4, averageViewers: 2, chatParticipants: 0,
    })
    renderPage()
    fireEvent.click(await screen.findByRole('switch', { name: '정보 보기' }))
    await screen.findByText('1280×720')

    fetchMyChannelMock.mockResolvedValue(CHANNEL)
    await act(() => vi.advanceTimersByTimeAsync(5000))

    for (const label of ['방송 시간', '해상도', '비트레이트', '동시 시청자', '최고 동시 시청자', '평균 동시 시청자', '채팅 참여자', 'FPS']) {
      expect(screen.getByText(label, { exact: true }).nextElementSibling?.textContent, label).toBe('-')
    }
  })

  it('should clear the previous metrics when stats returns null while the channel still reports live', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true })
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, live: true })
    statsMock.mockResolvedValueOnce({
      startedAt: '2026-12-04T05:00:00Z', width: 1280, height: 720, bitrateKbps: 2000,
      viewers: 3, peakViewers: 4, averageViewers: 2, chatParticipants: 1,
    })
    renderPage()
    fireEvent.click(await screen.findByRole('switch', { name: '정보 보기' }))
    const labels = ['방송 시간', '해상도', '비트레이트', '동시 시청자', '최고 동시 시청자', '평균 동시 시청자', '채팅 참여자']
    const cell = (label: string) => screen.getByText(label, { exact: true }).nextElementSibling?.textContent
    await screen.findByText('1280×720')
    for (const label of labels) expect(cell(label)).not.toBe('-')

    await act(() => vi.advanceTimersByTimeAsync(5000))

    await waitFor(() => {
      for (const label of labels) expect(cell(label)).toBe('-')
    })
    expect(statsMock).toHaveBeenCalledTimes(2)
    expect(screen.getByText('재생 /hls/live/7/index.m3u8')).toBeTruthy()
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

describe('QuickSettings', () => {
  it('should open the alerts page when 알림 설정 is clicked', async () => {
    renderPage()
    const quickSettings = await screen.findByRole('region', { name: '빠른 설정' })

    fireEvent.click(within(quickSettings).getByText('알림 설정'))

    expect(await screen.findByText('알림 화면')).not.toBeNull()
  })
})

// jsdom은 배치를 계산하지 않는다. 보이는 높이는 100, 한 줄은 20으로 정해 준다
function withLayout(list: HTMLElement) {
  Object.defineProperty(list, 'clientHeight', { configurable: true, get: () => 100 })
  Object.defineProperty(list, 'scrollHeight', { configurable: true, get: () => list.children.length * 20 })
  return list
}

function scrollTo(list: HTMLElement, top: number) {
  list.scrollTop = top
  fireEvent.scroll(list)
}

describe('StudioChat scroll', () => {
  async function openFilledChat() {
    renderPage()
    const chat = await screen.findByRole('region', { name: '채팅' })
    const list = withLayout(chat.querySelector<HTMLElement>('[aria-live]')!)
    receive({ type: 'RECENT', messages: Array.from({ length: 50 }, (_, i) => line(i)) })
    return { chat, list }
  }

  function line(n: number) {
    return { type: 'CHAT', id: `100-${n}`, memberId: 31, nickname: '철수', text: `글 ${n}`, badge: null, sentAt: 100 }
  }

  function receive(frame: object) {
    act(() => ChatSocket.roomConnections[0]!.dispatchEvent(
      new MessageEvent('message', { data: JSON.stringify(frame) })))
  }

  it('should follow new messages when the studio chat is near the bottom', async () => {
    const { list } = await openFilledChat()
    scrollTo(list, 880)

    receive(line(50))

    expect(list.scrollTop).toBe(1020)
  })

  it('should keep the studio chat position when a message arrives while reading older messages', async () => {
    const { list } = await openFilledChat()
    scrollTo(list, 300)

    receive(line(50))

    expect(list.scrollTop).toBe(300)
  })

  it('should move the studio chat to the bottom when I send a message from older messages', async () => {
    const { chat, list } = await openFilledChat()
    scrollTo(list, 300)
    const input = within(chat).getByRole('textbox', { name: '채팅 입력' })
    fireEvent.change(input, { target: { value: '내 글' } })

    fireEvent.submit(input.closest('form')!)

    expect(list.lastElementChild!.textContent).toContain('내 글')
    expect(list.scrollTop).toBe(1020)
  })

  it('should keep the studio rows of remaining messages when the oldest message is dropped', async () => {
    const { list } = await openFilledChat()
    receive({ type: 'RECENT', messages: Array.from({ length: 149 }, (_, i) => line(i + 50)) })
    receive({ type: 'ERROR', code: 'RATE_LIMITED', message: '잠시 후 다시 보내 주세요', badge: null })
    const rows = Array.from(list.children)
    expect(rows).toHaveLength(200)

    receive(line(199))

    expect(Array.from(list.children).slice(0, 199).map((row, i) => row === rows[i + 1])).toEqual(Array(199).fill(true))
  })
})

describe('StudioChat sending', () => {
  async function openChat() {
    const sent = vi.spyOn(ChatSocket.prototype, 'send')
    renderPage()
    const chat = await screen.findByRole('region', { name: '채팅' })
    const input = within(chat).getByRole<HTMLInputElement>('textbox', { name: '채팅 입력' })
    const list = withLayout(chat.querySelector<HTMLElement>('[aria-live]')!)
    function submit(text: string) {
      fireEvent.change(input, { target: { value: text } })
      fireEvent.submit(input.closest('form')!)
    }
    return { sent, chat: within(chat), input, list, submit }
  }

  function receive(frame: object) {
    act(() => ChatSocket.roomConnections[0]!.dispatchEvent(
      new MessageEvent('message', { data: JSON.stringify(frame) })))
  }

  function line(n: number) {
    return { type: 'CHAT', id: `100-${n}`, memberId: 31, nickname: '철수', text: `글 ${n}`, badge: null, sentAt: 100 }
  }

  function disconnect() {
    vi.useFakeTimers()
    vi.spyOn(Math, 'random').mockReturnValue(0)
    const socket = ChatSocket.roomConnections[0]!
    act(() => {
      socket.readyState = 3
      socket.close()
      socket.dispatchEvent(new Event('close'))
    })
  }

  function reconnect() {
    act(() => { vi.advanceTimersByTime(1000) })
    act(() => ChatSocket.roomConnections[0]!.dispatchEvent(new Event('open')))
  }

  it('should keep the studio text and the scroll position when sending while disconnected', async () => {
    const { input, list, submit } = await openChat()
    receive({ type: 'RECENT', messages: Array.from({ length: 50 }, (_, i) => line(i)) })
    scrollTo(list, 300)
    disconnect()

    submit('끊긴 동안 쓴 글')
    reconnect()
    receive(line(50))

    expect(input.value).toBe('끊긴 동안 쓴 글')
    expect(list.scrollTop).toBe(300)
  })

  it('should put the studio text back only when nothing else is typed after the rate limit rejects it', async () => {
    const { chat, input, submit } = await openChat()
    const rejected = { type: 'ERROR', code: 'RATE_LIMITED', message: '잠시 후 다시 보내 주세요', text: '거절된 글' }
    submit('거절된 글')
    receive(rejected)
    expect(input.value).toBe('거절된 글')
    expect(chat.getByRole('status').textContent).toBe('잠시 후 다시 보내 주세요')

    fireEvent.change(input, { target: { value: '쓰는 중' } })
    receive(rejected)
    expect(input.value).toBe('쓰는 중')
  })

  it('should send the kept studio text only when submitted again after reconnecting', async () => {
    const { sent, input, submit } = await openChat()
    disconnect()
    submit('끊긴 동안 쓴 글')

    reconnect()
    expect(sent).not.toHaveBeenCalled()

    fireEvent.submit(input.closest('form')!)
    expect(sent).toHaveBeenCalledExactlyOnceWith('{"text":"끊긴 동안 쓴 글"}')
    expect(input.value).toBe('')
  })

  it('should send 200 visible characters from the studio', async () => {
    const { sent, chat, submit } = await openChat()

    submit('가'.repeat(200))

    expect(sent).toHaveBeenCalledExactlyOnceWith(JSON.stringify({ text: '가'.repeat(200) }))
    expect(chat.queryByRole('alert')).toBeNull()
  })

  it('should keep 201 visible characters in the studio with the reason until the text is edited', async () => {
    const { sent, chat, input, submit } = await openChat()

    submit('가'.repeat(201))

    expect(sent).not.toHaveBeenCalled()
    expect(chat.getByRole('alert').textContent).toBe('메시지는 1~200자여야 합니다')
    expect(input.value).toBe('가'.repeat(201))

    fireEvent.change(input, { target: { value: '가'.repeat(200) } })
    expect(chat.queryByRole('alert')).toBeNull()
  })

  it('should send 4000 UTF-8 bytes from the studio but keep 4001 bytes with the reason', async () => {
    const { sent, chat, input, submit } = await openChat()
    const limit = ('😀' + '\u0301'.repeat(8)).repeat(200)
    const over = limit.slice(0, -1) + '\u20dd'

    submit(limit)
    submit(over)

    expect(sent).toHaveBeenCalledExactlyOnceWith(JSON.stringify({ text: limit }))
    expect(chat.getByRole('alert').textContent).toBe('메시지가 너무 깁니다. 이모지를 줄여 주세요')
    expect(input.value).toBe(over)
  })

  it('should not send from the studio when the text has only spaces', async () => {
    const { sent, chat, submit } = await openChat()

    submit(' \u3000\u00a0 ')

    expect(sent).not.toHaveBeenCalled()
    expect(chat.queryByRole('alert')).toBeNull()
  })

  it('should keep the studio text without sending when it has only invisible characters', async () => {
    const { sent, chat, input, submit } = await openChat()

    submit('\u200B\u3164')

    expect(sent).not.toHaveBeenCalled()
    expect(input.value).toBe('\u200B\u3164')
    expect(chat.queryByRole('alert')).toBeNull()
  })

  it('should send only the letter from the studio when thousands of spaces surround it', async () => {
    const { sent, submit } = await openChat()

    submit(' '.repeat(5000) + '가' + '\u3000'.repeat(5000))

    expect(sent).toHaveBeenCalledExactlyOnceWith('{"text":"가"}')
  })

  it('should count a joined emoji as one character in the studio', async () => {
    const { sent, submit } = await openChat()
    const text = '👨‍👩‍👧‍👦' + '가'.repeat(199)

    submit(text)

    expect(sent).toHaveBeenCalledExactlyOnceWith(JSON.stringify({ text }))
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

  it('should not list 활동 제한 해제 요청 when the chat settings menu opens', async () => {
    renderPage()

    fireEvent.click(await screen.findByRole('button', { name: '채팅 설정' }))

    const menu = within(screen.getByRole('menu', { name: '채팅 설정' }))
    expect(menu.getByRole('menuitem', { name: /저속 모드/ })).toBeTruthy()
    expect(menu.queryByRole('menuitem', { name: /해제 요청/ })).toBeNull()
  })

  async function clickAuthor(message: object, nickname: string) {
    renderPage()
    const chat = within(await screen.findByRole('region', { name: '채팅' }))
    act(() => ChatSocket.roomConnections[0]!.dispatchEvent(
      new MessageEvent('message', { data: JSON.stringify(message) })))
    fireEvent.click(chat.getByRole('button', { name: nickname }))
  }

  async function expectDialogFor(memberId: number, nickname: string) {
    const dialog = within(screen.getByRole('dialog', { name: '활동 제한' }))
    expect(dialog.getByText(nickname)).toBeTruthy()
    fireEvent.click(dialog.getByRole('button', { name: '제한' }))
    await waitFor(() => expect(vi.mocked(restrictMember).mock.lastCall?.[0]).toMatchObject({ memberId }))
  }

  it('should open the restriction dialog when a chat nickname is clicked', async () => {
    await clickAuthor({ type: 'CHAT', memberId: 31, nickname: '철수', text: '안녕', badge: null, sentAt: 1 }, '철수')

    await expectDialogFor(31, '철수')
  })

  it('should open the restriction dialog when a donation nickname is clicked', async () => {
    await clickAuthor({ type: 'DONATION', memberId: 32, nickname: '민수', amount: 1000, badge: null, sentAt: 1 }, '민수')

    await expectDialogFor(32, '민수')
  })

  it('should not make my own nickname clickable when my chat and donation are in the list', async () => {
    renderPage()
    const chat = within(await screen.findByRole('region', { name: '채팅' }))
    act(() => {
      for (const message of [
        { type: 'CHAT', memberId: 12, nickname: '방송인', text: '내 채팅', badge: null, sentAt: 1 },
        { type: 'DONATION', memberId: 12, nickname: '방송인', amount: 1000, text: '내 후원', badge: null, sentAt: 2 },
        { type: 'CHAT', memberId: 31, nickname: '철수', text: '안녕', badge: null, sentAt: 3 },
      ]) {
        ChatSocket.roomConnections[0]!.dispatchEvent(new MessageEvent('message', { data: JSON.stringify(message) }))
      }
    })

    expect(chat.getByText('내 채팅')).toBeTruthy()
    expect(chat.getByText('내 후원')).toBeTruthy()
    expect(chat.getByRole('button', { name: '철수' })).toBeTruthy()
    expect(chat.queryByRole('button', { name: /방송인/ })).toBeNull()
  })
})

describe('StudioBroadcastPage', () => {
  it('should keep NONE selected when a deferred REVIEW response arrives after remounting and saving NONE', async () => {
    const client = new QueryClient()
    const review = pendingChannel()
    const save = vi.mocked(saveReplaySetting)
    const first = { ...CHANNEL, replaySetting: 'REVIEW' as const }
    const second = { ...CHANNEL, replaySetting: 'NONE' as const }
    save.mockReturnValueOnce(review.promise).mockResolvedValueOnce(second)
    renderPage(false, client)
    fireEvent.click(await screen.findByRole('radio', { name: '확인 후 공개' }))
    await waitFor(() => expect(save).toHaveBeenCalledWith('REVIEW'))
    cleanup()
    fetchMyChannelMock.mockResolvedValue(first)
    renderPage(false, client)
    await waitFor(() => expect(screen.getByRole('radio', { name: '확인 후 공개', checked: true })).toBeDefined())
    fetchMyChannelMock.mockResolvedValue(second)
    fireEvent.click(screen.getByRole('radio', { name: '다시보기 없음' }))
    await waitFor(() => expect(screen.getByRole('radio', { name: '다시보기 없음', checked: true })).toBeDefined())
    await act(async () => { review.resolve(first) })
    await waitFor(() => expect(client.isMutating()).toBe(0))
    expect(client.getQueryData<ChannelResponse>(['myChannel', STREAMER.id])?.replaySetting).toBe('NONE')
    expect(screen.getByRole('radio', { name: '다시보기 없음', checked: true })).toBeDefined()
  })

  it('should show NONE after both saves settle when a deferred tag response cancels the channel refetch started by saving NONE before the next polling tick', async () => {
    const tag = pendingChannel()
    const lookup = pendingChannel()
    const tagged = { ...CHANNEL, tags: ['노래'] }
    const saved = { ...tagged, replaySetting: 'NONE' as const }
    vi.mocked(updateTags).mockReturnValueOnce(tag.promise)
    vi.mocked(saveReplaySetting).mockResolvedValueOnce(saved)
    const client = new QueryClient()
    renderPage(false, client)
    await enterTag('노래')
    fireEvent.click(addTagButton())
    await waitFor(() => expect(updateTags).toHaveBeenCalledWith(['노래']))
    fetchMyChannelMock.mockReturnValueOnce(lookup.promise).mockResolvedValue(saved)
    fireEvent.click(screen.getByRole('radio', { name: '다시보기 없음' }))
    await waitFor(() => expect(fetchMyChannelMock).toHaveBeenCalledTimes(2))
    await act(async () => { tag.resolve(tagged) })
    await waitFor(() => expect(client.isMutating()).toBe(0))
    expect(screen.getByRole('button', { name: '노래 태그 삭제' })).toBeDefined()
    expect(screen.getByRole('radio', { name: '다시보기 없음', checked: true })).toBeDefined()
  })

  it('should persist all three settings without a two day deletion notice when the owner reloads', async () => {
    let saved = CHANNEL
    fetchMyChannelMock.mockImplementation(async () => saved)
    const save = vi.mocked(saveReplaySetting)
    save.mockImplementation(async setting => (saved = { ...saved, replaySetting: setting }))
    renderPage()
    for (const [label, setting] of [
      ['확인 후 공개', 'REVIEW'], ['다시보기 없음', 'NONE'], ['자동 공개', 'AUTO'],
    ]) {
      fireEvent.click(await screen.findByRole('radio', { name: label }))
      await waitFor(() => expect(save).toHaveBeenLastCalledWith(setting))
      cleanup()
      renderPage()
      expect((await screen.findByRole('radio', { name: label }) as HTMLInputElement).checked).toBe(true)
      expect(screen.queryByText(/2일간 보관/)).toBeNull()
    }
  })
})
describe('StudioBroadcastPage recent messages', () => {
  it('should show recent chat and append live chat when the studio opens', async () => {
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, live: true })
    renderPage()
    const chat = await screen.findByRole('region', { name: '채팅' })
    const socket = ChatSocket.roomConnections[0]!
    expect(socket.url).toContain('recent=true')
    const messages = Array.from({ length: 50 }, (_, i) => ({
      type: i % 2 ? 'DONATION' : 'CHAT', amount: 1000, memberId: 31,
      nickname: '하늘', text: `글-${i + 11}`, badge: null, id: `100-${i}`,
    }))
    act(() => {
      socket.dispatchEvent(new MessageEvent('message', { data: JSON.stringify({ type: 'RECENT', messages }) }))
      socket.send(JSON.stringify({ text: '새 글' }))
    })
    expect(chat.textContent?.match(/글-\d+|새 글/g)).toEqual([...messages.map(item => item.text), '새 글'])
  })
})

describe('StudioChat login ended', () => {
  const textbox = () => screen.queryByRole('textbox', { name: '채팅 입력' })

  // 연결을 연 순서대로 담는다
  function recordSockets() {
    const opened: ChatSocket[] = []
    vi.stubGlobal('WebSocket', class extends ChatSocket {
      constructor(url: string) {
        super(url)
        opened.push(this)
      }
    })
    return opened
  }

  // 회원 조회는 스튜디오 화면 틀이 한다
  async function openStudio(client = createQueryClient()) {
    vi.mocked(fetchMe).mockResolvedValue(STREAMER)
    vi.stubGlobal('EventSource', FakeEventSource)
    vi.stubGlobal('fetch', vi.fn(async (url: string) => Response.json(url === '/api/studio/terms' ? { agreed: true } : null)))
    const opened = recordSockets()
    render(
      <QueryClientProvider client={client}>
        <MemoryRouter initialEntries={['/studio']}>
          <Routes>
            <Route path="/studio" element={<StudioLayout />}>
              <Route index element={<StudioBroadcastPage />} />
            </Route>
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )
    await screen.findByRole('textbox', { name: '채팅 입력' })
    return opened
  }

  function receive(socket: ChatSocket, frame: object) {
    act(() => { socket.dispatchEvent(new MessageEvent('message', { data: JSON.stringify(frame) })) })
  }

  const loginRequired = { type: 'ERROR', code: 'LOGIN_REQUIRED', message: '로그인이 필요합니다', badge: null }
  const unauthenticated = new ApiError(401, { code: 'UNAUTHENTICATED', message: '로그인이 필요합니다' })
  const title = () => screen.queryByLabelText<HTMLInputElement>(/방송 제목/)
  const typeTitle = () => fireEvent.change(title()!, { target: { value: '저장하지 않은 제목' } })

  // 로그인이 풀린 채 안내를 받는다. 채팅이 직접 확인한 답도 401이다
  async function endLogin(socket: ChatSocket) {
    vi.mocked(fetchMe).mockRejectedValueOnce(unauthenticated)
    receive(socket, loginRequired)
    await settle()
  }

  // 화면에 그려질 시간까지 준다
  const settle = () => act(async () => { await new Promise((resolve) => setTimeout(resolve, 50)) })

  // 탭으로 돌아오면 회원을 다시 조회한다
  async function returnToTab() {
    const calls = vi.mocked(fetchMe).mock.calls.length
    act(() => { window.dispatchEvent(new Event('visibilitychange')) })
    await waitFor(() => expect(vi.mocked(fetchMe).mock.calls.length).toBe(calls + 1))
    await settle()
  }

  it('should open one more connection and keep the messages when the member is looked up again after LOGIN_REQUIRED', async () => {
    const opened = await openStudio()
    receive(opened[0]!, { type: 'CHAT', id: '100-1', memberId: 31, nickname: '철수', text: '보던 글', badge: null, sentAt: 100 })
    await endLogin(opened[0]!)
    expect(textbox()).toBeNull()

    await returnToTab()

    expect(opened).toHaveLength(2)
    expect(textbox()).not.toBeNull()
    expect(screen.getByText('보던 글')).not.toBeNull()

    await returnToTab()
    expect(opened).toHaveLength(2)
  })

  it('should open one more connection and keep the messages and the unsaved title when LOGIN_REQUIRED arrives after logging in again', async () => {
    const opened = await openStudio()
    typeTitle()
    receive(opened[0]!, { type: 'CHAT', id: '100-1', memberId: 31, nickname: '철수', text: '보던 글', badge: null, sentAt: 100 })
    await returnToTab()

    receive(opened[0]!, loginRequired)
    await settle()

    expect(opened).toHaveLength(2)
    expect(textbox()).not.toBeNull()
    expect(screen.getByText('보던 글')).not.toBeNull()
    expect(title()?.value).toBe('저장하지 않은 제목')
  })

  it('should check the login again when LOGIN_REQUIRED arrives on the reopened connection', async () => {
    const opened = await openStudio()
    receive(opened[0]!, loginRequired)
    await settle()
    expect(opened).toHaveLength(2)

    receive(opened[1]!, loginRequired)
    await settle()

    expect(opened).toHaveLength(3)
    expect(textbox()).not.toBeNull()
  })

  it('should check the login once and stay read only with the unsaved title when LOGIN_REQUIRED arrives and the login has ended', async () => {
    const opened = await openStudio()
    typeTitle()
    const calls = vi.mocked(fetchMe).mock.calls.length

    await endLogin(opened[0]!)

    expect(vi.mocked(fetchMe).mock.calls.length).toBe(calls + 1)
    expect(opened).toHaveLength(1)
    expect(textbox()).toBeNull()
    expect(screen.getByRole('link', { name: '로그인하고 채팅에 참여하세요' })).not.toBeNull()
    expect(title()?.value).toBe('저장하지 않은 제목')

    await returnToTab()
    expect(opened).toHaveLength(2)
  })

  it('should stay read only on the same connection when the login check answers with another member', async () => {
    const opened = await openStudio()
    vi.mocked(fetchMe).mockResolvedValueOnce(OTHER_STREAMER)

    receive(opened[0]!, loginRequired)
    await settle()

    expect(opened).toHaveLength(1)
    expect(textbox()).toBeNull()
    expect(screen.getByRole('link', { name: '로그인하고 채팅에 참여하세요' })).not.toBeNull()
  })

  it('should not reconnect twice when the login check answers after the chat has already reconnected', async () => {
    const opened = await openStudio()
    let answer!: (member: MyInfoResponse) => void
    vi.mocked(fetchMe).mockReturnValueOnce(new Promise((resolve) => { answer = resolve }))
    receive(opened[0]!, loginRequired)
    await returnToTab()
    expect(opened).toHaveLength(2)

    answer(STREAMER)
    await settle()

    expect(opened).toHaveLength(2)
  })

  it('should reconnect when the member lookup succeeds after the clock has gone back', async () => {
    const client = createQueryClient()
    const opened = await openStudio(client)
    await endLogin(opened[0]!)
    const now = Date.now()
    vi.spyOn(Date, 'now').mockReturnValue(now - 60_000)

    await act(() => client.invalidateQueries({ queryKey: ['me'] }))
    await settle()

    expect(opened).toHaveLength(2)
  })

  it('should keep the same connection when the member is looked up again while still logged in', async () => {
    const opened = await openStudio()

    await returnToTab()

    expect(opened).toHaveLength(1)
    expect(textbox()).not.toBeNull()
  })

  it('should keep the unsaved title when the chat reconnects after logging in again', async () => {
    const opened = await openStudio()
    typeTitle()
    await endLogin(opened[0]!)

    await returnToTab()

    expect(opened).toHaveLength(2)
    expect(title()?.value).toBe('저장하지 않은 제목')
  })

  it('should not look the member up when the studio chat is shown', async () => {
    renderPage()
    await screen.findByRole('textbox', { name: '채팅 입력' })
    await settle()

    expect(fetchMe).not.toHaveBeenCalled()
  })
})

describe('StudioChat member switch', () => {
  it("should not show the previous member's chat when the signed-in member changes to one whose channel is cached", async () => {
    const client = new QueryClient()
    client.setQueryData(['myChannel', STREAMER.id], CHANNEL)
    client.setQueryData(['myChannel', OTHER_STREAMER.id], OTHER_CHANNEL)
    fetchMyChannelMock.mockReturnValue(new Promise(() => {}))
    const page = (member: MyInfoResponse) => (
      <QueryClientProvider client={client}>
        <MemoryRouter>
          <Routes>
            <Route element={<Outlet context={member} />}>
              <Route index element={<StudioBroadcastPage />} />
            </Route>
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>
    )
    ChatSocket.roomConnections = []
    const { rerender } = render(page(STREAMER))
    act(() => ChatSocket.roomConnections[0]!.dispatchEvent(new MessageEvent('message', {
      data: JSON.stringify({ type: 'CHAT', id: '100-1', memberId: 31, nickname: '철수', text: '앞 채널 글', badge: null, sentAt: 100 }),
    })))
    expect(screen.getByText('앞 채널 글')).not.toBeNull()

    rerender(page(OTHER_STREAMER))

    expect(screen.getByRole('link', { name: /내 방송 보기/ }).getAttribute('href')).toBe('/channels/8')
    expect(screen.queryByText('앞 채널 글')).toBeNull()
  })
})
