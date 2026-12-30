import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { FakeEventSource } from './fakeEventSource.ts'
import StudioHeader from './StudioHeader.tsx'

vi.mock('../api/notifications.ts', () => ({
  fetchUnreadNotifications: vi.fn(async () => ({ broadcastIds: [] })),
}))
vi.mock('../api/members.ts', () => ({
  fetchMe: vi.fn(async () => ({
    id: 1,
    email: 's@example.test',
    nickname: '하늘',
    role: 'STREAMER',
    profileImage: 'mine',
  })),
}))

beforeEach(() => vi.stubGlobal('EventSource', FakeEventSource))
afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe('StudioHeader', () => {
  it('should link 도움말 to the OBS guide', () => {
    render(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter>
          <StudioHeader onMenuClick={() => {}} />
        </MemoryRouter>
      </QueryClientProvider>,
    )
    expect(screen.getByRole('link', { name: '도움말' }).getAttribute('href')).toBe('/studio/guide/obs')
  })

  it('should show only live and video upload links and close the create dropdown on selection, Escape or outside click', () => {
    render(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter>
          <StudioHeader onMenuClick={() => {}} />
        </MemoryRouter>
      </QueryClientProvider>,
    )
    const create = screen.getByRole('button', { name: '만들기' })
    fireEvent.click(create)
    const menu = screen.getByRole('navigation', { name: '만들기' })
    expect(within(menu).getAllByRole('link').map(link => [link.textContent, link.getAttribute('href')])).toEqual([
      ['라이브 방송하기', '/studio/broadcast/live'],
      ['동영상 업로드', '/studio/content/videos?upload=1'],
    ])
    expect(screen.queryByText('클립 업로드')).toBeNull()
    fireEvent.keyDown(document, { key: 'Escape' })
    expect(document.activeElement).toBe(create)
    expect(create.getAttribute('aria-expanded')).toBe('false')
    fireEvent.click(create)
    fireEvent.mouseDown(document.body)
    expect(create.getAttribute('aria-expanded')).toBe('false')
    fireEvent.click(create)
    fireEvent.click(screen.getByRole('link', { name: '라이브 방송하기' }))
    expect(screen.queryByRole('navigation', { name: '만들기' })).toBeNull()
  })

  it('should show my profile image on the menu button', async () => {
    render(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter>
          <StudioHeader onMenuClick={() => {}} />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    const menu = await screen.findByRole('button', { name: '내 메뉴' })
    await waitFor(() => expect(menu.querySelector('img')?.getAttribute('src')).toBe('/images/mine.jpg'))
  })
})
