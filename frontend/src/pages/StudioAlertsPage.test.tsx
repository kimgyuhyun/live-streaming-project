import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchMyChannel } from '../api/channels.ts'
import { TTS_RATES } from './overlay.ts'
import StudioAlertsPage from './StudioAlertsPage.tsx'

vi.mock('../api/channels.ts', () => ({ fetchMyChannel: vi.fn() }))

const fetchMyChannelMock = vi.mocked(fetchMyChannel)

function renderPage() {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <StudioAlertsPage />
    </QueryClientProvider>,
  )
}

function section(name: string): HTMLElement {
  return screen.getByRole('region', { name })
}

beforeEach(() => {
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
  })
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe('StudioAlertsPage', () => {
  it('should show the 채팅창, 후원 알림, 후원 알림 설정 sections from top to bottom', async () => {
    renderPage()
    await screen.findByRole('region', { name: '채팅창' })

    const titles = screen.getAllByRole('heading', { level: 2 }).map((heading) => heading.textContent)
    expect(titles).toEqual(['채팅창', '후원 알림', '후원 알림 설정'])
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
    vi.stubGlobal('speechSynthesis', { speak, cancel: vi.fn() })
    vi.stubGlobal('SpeechSynthesisUtterance', function (this: { text: string }, text: string) {
      this.text = text
    })
    renderPage()
    const settings = within(await screen.findByRole('region', { name: '후원 알림 설정' }))
    fireEvent.change(settings.getByRole('slider', { name: 'TTS 볼륨' }), { target: { value: '50' } })
    fireEvent.click(settings.getByRole('radio', { name: '빠름' }))

    fireEvent.click(settings.getByRole('button', { name: '미리듣기' }))

    const utterance = speak.mock.calls[0][0]
    expect([utterance.volume, utterance.rate, utterance.text.length > 0]).toEqual([0.5, TTS_RATES.fast, true])
  })

  it('should disable the TTS volume, speed and 미리듣기 when TTS is off', async () => {
    renderPage()
    const settings = within(await screen.findByRole('region', { name: '후원 알림 설정' }))

    fireEvent.click(settings.getByRole('switch', { name: 'TTS' }))

    expect([
      (settings.getByRole('slider', { name: 'TTS 볼륨' }) as HTMLInputElement).disabled,
      (settings.getByRole('radio', { name: '보통' }) as HTMLInputElement).disabled,
      (settings.getByRole('button', { name: '미리듣기' }) as HTMLButtonElement).disabled,
    ]).toEqual([true, true, true])
  })
})
