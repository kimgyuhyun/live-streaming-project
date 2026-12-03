import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchMyChannel } from '../api/channels.ts'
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
  it('should show the 채팅창 section above the 후원 알림 section', async () => {
    renderPage()
    await screen.findByRole('region', { name: '채팅창' })

    const titles = screen.getAllByRole('heading', { level: 2 }).map((heading) => heading.textContent)
    expect(titles).toEqual(['채팅창', '후원 알림'])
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
})
