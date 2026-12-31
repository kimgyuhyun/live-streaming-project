import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchMyChannel } from '../api/channels.ts'
import { ApiError } from '../api/client.ts'
import { fetchMe } from '../api/members.ts'
import { createQueryClient } from '../api/queryClient.ts'
import { fetchStreamKey, issueStreamKey } from '../api/streamKey.ts'
import { fetchStudioTerms } from '../api/studioTerms.ts'
import { FakeEventSource } from '../components/fakeEventSource.ts'
import { STUDIO_TERMS_KEY } from '../components/useStudioEntry.tsx'
import StudioSettingsPage from '../pages/StudioSettingsPage.tsx'
import StudioLayout from './StudioLayout.tsx'

vi.mock('../api/members.ts', () => ({ fetchMe: vi.fn() }))
vi.mock('../api/channels.ts', () => ({ fetchMyChannel: vi.fn(), updateChannel: vi.fn(), updateTitle: vi.fn() }))
vi.mock('../api/streamKey.ts', () => ({ fetchStreamKey: vi.fn(), issueStreamKey: vi.fn() }))
vi.mock('../api/studioTerms.ts', () => ({ fetchStudioTerms: vi.fn(), agreeStudioTerms: vi.fn() }))

const fetchMeMock = vi.mocked(fetchMe)
const fetchMyChannelMock = vi.mocked(fetchMyChannel)
const fetchStreamKeyMock = vi.mocked(fetchStreamKey)
const issueStreamKeyMock = vi.mocked(issueStreamKey)
const fetchStudioTermsMock = vi.mocked(fetchStudioTerms)

function renderStudio(client = new QueryClient()) {
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={['/studio/broadcast/settings']}>
        <Routes>
          <Route path="/" element={<p>홈 화면</p>} />
          {/* 설정 화면이 스튜디오 채널을 읽는다. 약관 전에는 이 화면까지 가지 않아야 한다 */}
          <Route path="/studio" element={<StudioLayout />}>
            <Route path="broadcast/settings" element={<StudioSettingsPage />} />
          </Route>
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

// 이미 받은 값이 있는 채로 다시 조회하고, 그 결과가 화면에 그려질 때까지 기다린다
async function refetch(client: QueryClient, queryKey: readonly unknown[]) {
  await act(async () => {
    await client.invalidateQueries({ queryKey, exact: true })
    await new Promise((resolve) => setTimeout(resolve, 0))
  })
}

// 설정 화면에 저장하지 않은 채널 이름을 넣는다
async function typeChannelName(text: string) {
  fireEvent.change(await screen.findByLabelText('채널 이름'), { target: { value: text } })
}

function channelName() {
  return (screen.queryByLabelText('채널 이름') as HTMLInputElement | null)?.value
}

beforeEach(() => {
  vi.stubGlobal('EventSource', FakeEventSource)
  fetchMeMock.mockReset().mockResolvedValue({ id: 1, email: 's@example.test', nickname: '하늘', role: 'STREAMER', profileImage: null })
  fetchMyChannelMock
    .mockReset()
    .mockResolvedValue({ id: 7, name: '하늘', description: '', live: false, title: '하늘의 방송', demo: false, followerCount: 0, viewerCount: 0, category: null, tags: [], links: [], images: { profile: null, preview: null, banner: null } })
  fetchStreamKeyMock.mockReset().mockResolvedValue({ keyPrefix: null, obsServer: 'rtmp://localhost/live' })
  fetchStudioTermsMock.mockReset()
})

afterEach(cleanup)

describe('StudioLayout', () => {
  it('should show the studio when the streamer has agreed', async () => {
    fetchStudioTermsMock.mockResolvedValue({ agreed: true })

    renderStudio()

    expect(await screen.findByRole('heading', { name: '방송 설정' })).not.toBeNull()
  })

  it('should show the studio when an operator has agreed', async () => {
    fetchMeMock.mockResolvedValue({ id: 2, email: 'o@example.test', nickname: '운영자', role: 'OPERATOR', profileImage: null })
    fetchStudioTermsMock.mockResolvedValue({ agreed: true })

    renderStudio()

    expect(await screen.findByRole('heading', { name: '방송 설정' })).not.toBeNull()
  })

  it('should show the terms popup and not request the studio channel when the streamer has not agreed', async () => {
    fetchStudioTermsMock.mockResolvedValue({ agreed: false })

    renderStudio()

    expect(await screen.findByRole('dialog', { name: '약관 동의' })).not.toBeNull()
    expect(fetchMyChannelMock).not.toHaveBeenCalled()
  })

  it('should go to the home page when the popup is cancelled on /studio', async () => {
    fetchStudioTermsMock.mockResolvedValue({ agreed: false })
    renderStudio()

    fireEvent.click(await screen.findByRole('button', { name: '취소' }))

    expect(await screen.findByText('홈 화면')).not.toBeNull()
  })

  it('should keep the unsaved input when a member refetch fails', async () => {
    fetchStudioTermsMock.mockResolvedValue({ agreed: true })
    const client = new QueryClient()
    renderStudio(client)
    await typeChannelName('바다')
    fetchMeMock.mockRejectedValue(new TypeError('Failed to fetch'))

    await refetch(client, ['me'])

    expect(channelName()).toBe('바다')
  })

  it('should keep the unsaved input when a terms refetch fails', async () => {
    fetchStudioTermsMock.mockResolvedValue({ agreed: true })
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    renderStudio(client)
    await typeChannelName('바다')
    fetchStudioTermsMock.mockRejectedValue(new ApiError(502, null))

    await refetch(client, STUDIO_TERMS_KEY)

    expect(channelName()).toBe('바다')
  })

  it('should ask to log in when a member refetch answers 401', async () => {
    fetchStudioTermsMock.mockResolvedValue({ agreed: true })
    const client = createQueryClient()
    renderStudio(client)
    await screen.findByRole('heading', { name: '방송 설정' })
    fetchMeMock.mockRejectedValue(new ApiError(401, null))

    await refetch(client, ['me'])

    expect(screen.queryByRole('link', { name: '로그인' })).not.toBeNull()
    expect(screen.queryByRole('heading', { name: '방송 설정' })).toBeNull()
  })
})

describe('StudioSettingsPage', () => {
  it('should keep the unsaved channel name when a channel refetch fails', async () => {
    fetchStudioTermsMock.mockResolvedValue({ agreed: true })
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    renderStudio(client)
    await typeChannelName('바다')
    fetchMyChannelMock.mockRejectedValue(new ApiError(502, null))

    await refetch(client, ['myChannel'])

    expect(channelName()).toBe('바다')
  })

  it('should show the new channel name when a channel refetch returns the channel of another account', async () => {
    fetchStudioTermsMock.mockResolvedValue({ agreed: true })
    const client = new QueryClient()
    renderStudio(client)
    await typeChannelName('바다')
    const channel = await fetchMyChannelMock.mock.results[0].value
    fetchMyChannelMock.mockResolvedValue({ ...channel, id: 8, name: '구름' })

    await refetch(client, ['myChannel'])

    expect(channelName()).toBe('구름')
  })

  it('should drop the issued stream key when a channel refetch returns the channel of another account', async () => {
    fetchStudioTermsMock.mockResolvedValue({ agreed: true })
    issueStreamKeyMock.mockResolvedValue({
      streamKey: 'abcdNEWKEY', keyPrefix: 'abcd', obsServer: 'rtmp://localhost/live', obsStreamKey: '7?key=abcdNEWKEY',
    })
    const client = new QueryClient()
    renderStudio(client)
    fireEvent.click(await screen.findByRole('button', { name: '발급' }))
    await screen.findByText(/한 번만 보여 줍니다/)
    const channel = await fetchMyChannelMock.mock.results[0].value
    fetchMyChannelMock.mockResolvedValue({ ...channel, id: 8, name: '구름' })

    await refetch(client, ['myChannel'])

    expect(screen.getByRole<HTMLButtonElement>('button', { name: '스트림 키 복사' }).disabled).toBe(true)
  })

  it('should not keep the settings when a channel refetch answers 401', async () => {
    fetchStudioTermsMock.mockResolvedValue({ agreed: true })
    const client = createQueryClient({ queries: { retry: false } })
    renderStudio(client)
    await screen.findByRole('heading', { name: '방송 설정' })
    fetchMyChannelMock.mockRejectedValue(new ApiError(401, { message: '로그인이 필요합니다' }))

    await refetch(client, ['myChannel'])

    expect(screen.queryByText('로그인이 필요합니다')).not.toBeNull()
    expect(screen.queryByLabelText('채널 이름')).toBeNull()
  })
})
