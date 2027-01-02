import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Outlet, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchMyChannel, updateChannel, type ChannelResponse } from '../api/channels.ts'
import { ApiError } from '../api/client.ts'
import type { MyInfoResponse } from '../api/members.ts'
import StudioSettingsPage from './StudioSettingsPage.tsx'

vi.mock('../api/channels.ts', () => ({ fetchMyChannel: vi.fn(), updateChannel: vi.fn() }))
vi.mock('../api/streamKey.ts', () => ({
  fetchStreamKey: vi.fn(async () => ({ keyPrefix: null, obsServer: 'rtmp://localhost/live' })),
  issueStreamKey: vi.fn(),
}))
vi.mock('../api/chatSettings.ts', () => ({
  fetchChatSettings: vi.fn(async () => ({ audience: 'ALL', slowModeEnabled: false, slowModeSeconds: 3 })),
  updateAudience: vi.fn(),
  updateSlowMode: vi.fn(),
}))
vi.mock('../api/chatBannedWords.ts', () => ({
  fetchBannedWords: vi.fn(async () => []), addBannedWord: vi.fn(), deleteBannedWord: vi.fn(),
}))

const fetchMyChannelMock = vi.mocked(fetchMyChannel)
const updateChannelMock = vi.mocked(updateChannel)

const CHANNEL: ChannelResponse = {
  id: 7,
  name: '하늘',
  description: '안녕하세요',
  live: false,
  title: '하늘의 방송',
  demo: false,
  followerCount: 0,
  viewerCount: 0,
  category: null,
  tags: [],
  links: [],
  images: { profile: null, preview: null, banner: null },
}

const STREAMER: MyInfoResponse = { id: 12, email: 'studio@example.com', nickname: '하늘', role: 'STREAMER', profileImage: null }

async function renderPage() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <Routes>
          <Route element={<Outlet context={STREAMER} />}>
            <Route index element={<StudioSettingsPage />} />
          </Route>
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
  await screen.findByLabelText('채널 이름')
  return client
}

function nameInput() {
  return screen.getByLabelText<HTMLInputElement>('채널 이름')
}

function descriptionInput() {
  return screen.getByLabelText<HTMLTextAreaElement>('소개')
}

function write(input: HTMLElement, value: string) {
  fireEvent.change(input, { target: { value } })
}

function save() {
  fireEvent.click(screen.getByRole('button', { name: '저장' }))
}

// 5초마다 도는 조회를 한 번 넘긴다
async function nextLookup() {
  const before = fetchMyChannelMock.mock.calls.length
  await act(() => vi.advanceTimersByTimeAsync(5000))
  expect(fetchMyChannelMock.mock.calls.length).toBeGreaterThan(before)
}

// 다른 탭에서 바꾼 값이 다음 조회로 들어온다
async function changedInAnotherTab(changed: Partial<ChannelResponse>) {
  fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, ...changed })
  await nextLookup()
}

beforeEach(() => {
  vi.useFakeTimers({ shouldAdvanceTime: true })
  fetchMyChannelMock.mockReset().mockResolvedValue(CHANNEL)
  // 저장한 뒤에는 서버의 채널 조회도 바뀐 값을 준다
  updateChannelMock.mockReset().mockImplementation(async (_id, req) => {
    const updated = { ...CHANNEL, ...req }
    fetchMyChannelMock.mockResolvedValue(updated)
    return updated
  })
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
})

describe('StudioSettingsPage', () => {
  it('should send the name changed in another tab when only the description is edited', async () => {
    await renderPage()
    await changedInAnotherTab({ name: '새 이름' })

    write(descriptionInput(), '새 소개')
    save()

    await waitFor(() =>
      expect(updateChannelMock).toHaveBeenCalledExactlyOnceWith(7, { name: '새 이름', description: '새 소개' }),
    )
  })

  it('should send the description changed in another tab when only the name is edited', async () => {
    await renderPage()
    await changedInAnotherTab({ description: '새 소개' })

    write(nameInput(), '새 이름')
    save()

    await waitFor(() =>
      expect(updateChannelMock).toHaveBeenCalledExactlyOnceWith(7, { name: '새 이름', description: '새 소개' }),
    )
  })

  it('should show newly fetched values in fields that are not edited', async () => {
    await renderPage()

    await changedInAnotherTab({ name: '새 이름', description: '새 소개' })

    expect([nameInput().value, descriptionInput().value]).toEqual(['새 이름', '새 소개'])
  })

  it('should keep the fields being edited when newer values are fetched', async () => {
    await renderPage()
    write(nameInput(), '쓰던 이름')
    write(descriptionInput(), '쓰던 소개')

    await changedInAnotherTab({ name: '새 이름', description: '새 소개' })

    expect([nameInput().value, descriptionInput().value]).toEqual(['쓰던 이름', '쓰던 소개'])
  })

  it('should keep the edited values and show the reason when saving fails', async () => {
    updateChannelMock.mockRejectedValue(new ApiError(400, { message: '채널 이름은 2~20자입니다' }))
    await renderPage()
    write(nameInput(), '쓰')
    write(descriptionInput(), '쓰던 소개')

    save()

    expect((await screen.findByRole('alert')).textContent).toBe('채널 이름은 2~20자입니다')
    await nextLookup()
    expect([nameInput().value, descriptionInput().value]).toEqual(['쓰', '쓰던 소개'])
  })

  it('should keep showing the saved values while the lookup after saving is held open', async () => {
    await renderPage()
    updateChannelMock.mockImplementation(async (_id, req) => {
      fetchMyChannelMock.mockReturnValue(new Promise(() => {}))
      return { ...CHANNEL, ...req }
    })
    write(nameInput(), '새 이름')
    write(descriptionInput(), '새 소개')

    save()
    await waitFor(() => expect(fetchMyChannelMock).toHaveBeenCalledTimes(2))

    expect([nameInput().value, descriptionInput().value]).toEqual(['새 이름', '새 소개'])
  })

  it('should keep showing the saved values when the lookup after saving fails', async () => {
    const client = await renderPage()
    updateChannelMock.mockImplementation(async (_id, req) => {
      fetchMyChannelMock.mockRejectedValue(new ApiError(500, { message: '조회 실패' }))
      return { ...CHANNEL, ...req }
    })
    write(nameInput(), '새 이름')
    write(descriptionInput(), '새 소개')

    save()
    await screen.findByText('저장했습니다')
    await waitFor(() => expect(client.getQueryState(['myChannel'])?.status).toBe('error'))

    expect([nameInput().value, descriptionInput().value]).toEqual(['새 이름', '새 소개'])
  })

  it('should show values changed in another tab after the edited fields are saved', async () => {
    await renderPage()
    write(nameInput(), '저장한 이름')
    write(descriptionInput(), '저장한 소개')
    save()
    await screen.findByText('저장했습니다')

    await changedInAnotherTab({ name: '새 이름', description: '새 소개' })

    expect([nameInput().value, descriptionInput().value]).toEqual(['새 이름', '새 소개'])
  })

  it('should send the name changed in another tab when the lookup after saving the name failed once', async () => {
    const client = await renderPage()
    updateChannelMock.mockImplementationOnce(async (_id, req) => {
      fetchMyChannelMock.mockRejectedValueOnce(new ApiError(500, { message: '조회 실패' }))
      return { ...CHANNEL, ...req }
    })
    write(nameInput(), '저장한 이름')
    save()
    await screen.findByText('저장했습니다')
    await waitFor(() => expect(client.getQueryState(['myChannel'])?.status).toBe('error'))
    await changedInAnotherTab({ name: '새 이름' })

    write(descriptionInput(), '새 소개')
    save()

    await waitFor(() => expect(updateChannelMock).toHaveBeenCalledTimes(2))
    expect(updateChannelMock).toHaveBeenLastCalledWith(7, { name: '새 이름', description: '새 소개' })
  })

  it('should keep the values edited further while saving after the response arrives', async () => {
    await renderPage()
    let respond!: () => void
    updateChannelMock.mockImplementation((_id, req) => new Promise((resolve) => {
      respond = () => {
        const updated = { ...CHANNEL, ...req }
        fetchMyChannelMock.mockResolvedValue(updated)
        resolve(updated)
      }
    }))
    write(nameInput(), '보낸 이름')
    write(descriptionInput(), '보낸 소개')
    save()
    await waitFor(() => expect(updateChannelMock).toHaveBeenCalledOnce())

    write(nameInput(), '더 고친 이름')
    write(descriptionInput(), '더 고친 소개')
    await act(async () => respond())
    await screen.findByText('저장했습니다')
    await nextLookup()

    expect([nameInput().value, descriptionInput().value]).toEqual(['더 고친 이름', '더 고친 소개'])
  })
})
