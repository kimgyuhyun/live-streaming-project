import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchMyChannel } from '../api/channels.ts'
import { ApiError } from '../api/client.ts'
import { fetchAlertSettings, saveAlertSettings, type DonationAlertSettings } from '../api/donationAlertSettings.ts'
import StudioAlertsPage from './StudioAlertsPage.tsx'

vi.mock('../api/channels.ts', () => ({ fetchMyChannel: vi.fn() }))
vi.mock('../api/donationAlertSettings.ts', () => ({
  fetchAlertSettings: vi.fn(),
  saveAlertSettings: vi.fn(),
}))

const fetchMyChannelMock = vi.mocked(fetchMyChannel)
const fetchSettings = vi.mocked(fetchAlertSettings)
const saveSettings = vi.mocked(saveAlertSettings)
const defaults: DonationAlertSettings = {
  soundEnabled: true, soundVolume: 70, ttsEnabled: true, ttsVolume: 70, ttsRate: 'NORMAL',
}

function renderPage(client = new QueryClient()) {
  render(
    <QueryClientProvider client={client}>
      <StudioAlertsPage />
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

// 저장하지 않은 알림 소리 볼륨을 넣는다
async function dragVolume(value: string) {
  fireEvent.change(await screen.findByRole('slider', { name: '알림 소리 볼륨' }), { target: { value } })
}

function volume() {
  return screen.queryByRole<HTMLInputElement>('slider', { name: '알림 소리 볼륨' })?.value
}

function section(name: string): HTMLElement {
  return screen.getByRole('region', { name })
}

beforeEach(() => {
  fetchSettings.mockReset().mockResolvedValue(defaults)
  saveSettings.mockReset().mockImplementation(async (settings) => settings)
  fetchMyChannelMock.mockReset()
  fetchMyChannelMock.mockResolvedValue({
    id: 7,
    name: '하늘',
    description: '',
    live: false,
    title: '',
    demo: false,
    followerCount: 0,
    viewerCount: 0,
    category: null,
  tags: [],
    links: [],
    images: { profile: null, preview: null, banner: null },
  })
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe('StudioAlertsPage', () => {
  it('should show the 채팅창, 후원 알림, 후원 알림 설정 sections from top to bottom', async () => {
    renderPage()
    await screen.findByRole('region', { name: '후원 알림 설정' })

    const titles = screen.getAllByRole('heading', { level: 2 }).map((heading) => heading.textContent)
    expect(titles).toEqual(['채팅창', '후원 알림', '후원 알림 설정', 'TTS 재생 페이지'])
  })

  it('should hide the 채팅창 URL until the show button is clicked', async () => {
    renderPage()
    const chat = within(await screen.findByRole('region', { name: '채팅창' }))
    const hidden = chat.getByTestId('overlay-url').textContent

    fireEvent.click(chat.getByRole('button', { name: '채팅창 URL 보기' }))

    expect([hidden?.includes('/overlay/'), chat.getByTestId('overlay-url').textContent]).toEqual([
      false,
      `${window.location.origin}/overlay/7/chat`,
    ])
  })

  it('should copy the 후원 알림 URL for channel 7', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined)
    vi.stubGlobal('navigator', { ...navigator, clipboard: { writeText } })
    renderPage()
    const alerts = within(await screen.findByRole('region', { name: '후원 알림' }))

    fireEvent.click(alerts.getByRole('button', { name: '후원 알림 URL 복사' }))

    expect(writeText).toHaveBeenCalledWith(`${window.location.origin}/overlay/7/donations`)
  })

  it('should open the 후원 알림 URL in a new tab from 열기', async () => {
    renderPage()
    await screen.findByRole('region', { name: '후원 알림' })

    const open = within(section('후원 알림')).getByRole('link', { name: '후원 알림 URL 열기' })
    expect([open.getAttribute('href'), open.getAttribute('target')]).toEqual([
      `${window.location.origin}/overlay/7/donations`,
      '_blank',
    ])
  })

  it('should start with sound and TTS on at 70% and normal speed', async () => {
    renderPage()
    const settings = within(await screen.findByRole('region', { name: '후원 알림 설정' }))

    expect([
      (settings.getByRole('switch', { name: '알림 소리' }) as HTMLInputElement).checked,
      (settings.getByRole('slider', { name: '알림 소리 볼륨' }) as HTMLInputElement).value,
      (settings.getByRole('switch', { name: 'TTS' }) as HTMLInputElement).checked,
      (settings.getByRole('slider', { name: 'TTS 볼륨' }) as HTMLInputElement).value,
      (settings.getByRole('radio', { name: '보통' }) as HTMLInputElement).checked,
    ]).toEqual([true, '70', true, '70', true])
  })

  it('should show the volume as a percent while it is dragged', async () => {
    renderPage()
    const settings = within(await screen.findByRole('region', { name: '후원 알림 설정' }))

    fireEvent.change(settings.getByRole('slider', { name: 'TTS 볼륨' }), { target: { value: '35' } })

    expect(settings.getByText('35%')).toBeTruthy()
  })

  it('should read a sample donation with the chosen TTS volume and speed on 미리듣기', async () => {
    const speak = vi.fn()
    vi.stubGlobal('speechSynthesis', { speak, cancel: vi.fn(), getVoices: () => [] })
    vi.stubGlobal('SpeechSynthesisUtterance', function (this: { text: string }, text: string) {
      this.text = text
    })
    renderPage()
    const settings = within(await screen.findByRole('region', { name: '후원 알림 설정' }))
    fireEvent.change(settings.getByRole('slider', { name: 'TTS 볼륨' }), { target: { value: '50' } })
    fireEvent.click(settings.getByRole('radio', { name: '빠름' }))

    fireEvent.click(settings.getByRole('button', { name: '미리듣기' }))

    const utterance = speak.mock.calls[0][0]
    expect([utterance.volume, utterance.rate, utterance.text.length > 0]).toEqual([0.5, 1.3, true])
  })

  it('should disable the TTS volume, speed and 미리듣기 when TTS is off', async () => {
    vi.stubGlobal('speechSynthesis', {})
    vi.stubGlobal('SpeechSynthesisUtterance', function () {})
    renderPage()
    const settings = within(await screen.findByRole('region', { name: '후원 알림 설정' }))

    expect((settings.getByRole('button', { name: '미리듣기' }) as HTMLButtonElement).disabled).toBe(false)
    fireEvent.click(settings.getByRole('switch', { name: 'TTS' }))

    expect([
      (settings.getByRole('slider', { name: 'TTS 볼륨' }) as HTMLInputElement).disabled,
      (settings.getByRole('radio', { name: '보통' }) as HTMLInputElement).disabled,
      (settings.getByRole('button', { name: '미리듣기' }) as HTMLButtonElement).disabled,
    ]).toEqual([true, true, true])
  })

  it('should show all five saved settings when the alerts page opens', async () => {
    fetchSettings.mockResolvedValue({ ...defaults, soundEnabled: false, soundVolume: 23, ttsEnabled: false, ttsVolume: 48, ttsRate: 'FASTER' })
    renderPage()
    const settings = within(await screen.findByRole('region', { name: '후원 알림 설정' }))

    expect(fetchSettings).toHaveBeenCalledWith(7)
    expect([
      (settings.getByRole('switch', { name: '알림 소리' }) as HTMLInputElement).checked,
      (settings.getByRole('slider', { name: '알림 소리 볼륨' }) as HTMLInputElement).value,
      (settings.getByRole('switch', { name: 'TTS' }) as HTMLInputElement).checked,
      (settings.getByRole('slider', { name: 'TTS 볼륨' }) as HTMLInputElement).value,
      (settings.getByRole('radio', { name: '매우빠름' }) as HTMLInputElement).checked,
    ]).toEqual([false, '23', false, '48', true])
  })

  it('should save the edited settings and show the success message', async () => {
    renderPage()
    const settings = within(await screen.findByRole('region', { name: '후원 알림 설정' }))
    fireEvent.change(settings.getByRole('slider', { name: '알림 소리 볼륨' }), { target: { value: '20' } })
    fireEvent.click(settings.getByRole('switch', { name: '알림 소리' }))
    fireEvent.change(settings.getByRole('slider', { name: 'TTS 볼륨' }), { target: { value: '95' } })
    fireEvent.click(settings.getByRole('radio', { name: '빠름' }))
    fireEvent.click(settings.getByRole('switch', { name: 'TTS' }))

    fireEvent.click(settings.getByRole('button', { name: /^저장$/ }))

    expect(await settings.findByText('저장했습니다')).toBeTruthy()
    expect(saveSettings).toHaveBeenCalledExactlyOnceWith({
      soundEnabled: false, soundVolume: 20, ttsEnabled: false, ttsVolume: 95, ttsRate: 'FAST',
    })
  })

  it('should show the server error when saving settings fails', async () => {
    saveSettings.mockRejectedValue(new ApiError(500, { message: '저장에 실패했습니다' }))
    renderPage()
    const settings = within(await screen.findByRole('region', { name: '후원 알림 설정' }))
    fireEvent.click(settings.getByRole('switch', { name: '알림 소리' }))

    fireEvent.click(settings.getByRole('button', { name: /^저장$/ }))

    expect((await settings.findByRole('alert')).textContent).toBe('저장에 실패했습니다')
    expect(settings.queryByText('저장했습니다')).toBeNull()
  })

  it('should preview the sample with the Google Korean voice and selected volume and rate', async () => {
    const speak = vi.fn()
    const google = { name: 'Google 한국의', lang: 'ko-KR' }
    const heami = { name: 'Microsoft Heami', lang: 'ko-KR' }
    vi.stubGlobal('speechSynthesis', { speak, cancel: vi.fn(), getVoices: () => [heami, google] })
    vi.stubGlobal('SpeechSynthesisUtterance', function (this: { text: string }, text: string) {
      this.text = text
    })
    renderPage()
    const settings = within(await screen.findByRole('region', { name: '후원 알림 설정' }))
    fireEvent.change(settings.getByRole('slider', { name: 'TTS 볼륨' }), { target: { value: '60' } })
    fireEvent.click(settings.getByRole('radio', { name: '매우빠름' }))

    fireEvent.click(settings.getByRole('button', { name: '미리듣기' }))

    expect(speak).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({ voice: google, volume: 0.6, rate: 1.6 }))
  })

  it('should disable preview when browser speech is unavailable', async () => {
    vi.stubGlobal('speechSynthesis', undefined)
    renderPage()
    const settings = within(await screen.findByRole('region', { name: '후원 알림 설정' }))

    expect((settings.getByRole('switch', { name: 'TTS' }) as HTMLInputElement).checked).toBe(true)
    expect((settings.getByRole('button', { name: '미리듣기' }) as HTMLButtonElement).disabled).toBe(true)
  })

  it('should show the TTS page link and Chrome and OBS instructions', async () => {
    renderPage()
    const playback = within(await screen.findByRole('region', { name: 'TTS 재생 페이지' }))
    const link = playback.getByRole('link', { name: 'TTS 재생 페이지 열기' })

    expect(link.getAttribute('href')).toBe(`${window.location.origin}/overlay/7/tts`)
    expect(link.getAttribute('target')).toBe('_blank')
    expect(playback.getByText(/Chrome.*시작/)).toBeTruthy()
    expect(playback.getByText(/탭을 닫지/)).toBeTruthy()
    expect(playback.getByText(/OBS.*데스크톱 오디오/)).toBeTruthy()
  })

  it('should keep the unsaved volume when a channel refetch fails', async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    renderPage(client)
    await dragVolume('32')
    fetchMyChannelMock.mockRejectedValue(new ApiError(502, null))

    await refetch(client, ['myChannel'])

    expect(volume()).toBe('32')
  })
})

describe('DonationAlertSettings', () => {
  it('should keep the saved values when a background settings fetch starts before save and resolves with the old values after save succeeds', async () => {
    const client = new QueryClient()
    const queryKey = ['donationAlertSettings', 7]
    let resolveOld!: (settings: DonationAlertSettings) => void
    const oldResponse = new Promise<DonationAlertSettings>((resolve) => { resolveOld = resolve })
    fetchSettings.mockResolvedValueOnce(defaults).mockReturnValueOnce(oldResponse)
    renderPage(client)
    const settings = within(await screen.findByRole('region', { name: '후원 알림 설정' }))
    const savedVolume = settings.getByRole<HTMLInputElement>('slider', { name: '알림 소리 볼륨' })
    expect(savedVolume.value).toBe('70')

    const refresh = client.refetchQueries({ queryKey })
    expect(fetchSettings.mock.calls).toEqual([[7], [7]])
    expect(client.isFetching({ queryKey })).toBe(1)
    fireEvent.change(savedVolume, { target: { value: '32' } })
    fireEvent.click(settings.getByRole('button', { name: /^저장$/ }))
    expect(await settings.findByText('저장했습니다')).toBeTruthy()
    expect(savedVolume.value).toBe('32')

    await act(async () => {
      resolveOld(defaults)
      await refresh
    })

    expect(client.getQueryData(queryKey)).toEqual({ ...defaults, soundVolume: 32 })
    expect(savedVolume.value).toBe('32')
  })

  it('should keep the unsaved volume when a settings refetch fails', async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    renderPage(client)
    await dragVolume('32')
    fetchSettings.mockRejectedValue(new ApiError(502, null))

    await refetch(client, ['donationAlertSettings', 7])

    expect(volume()).toBe('32')
  })
})
