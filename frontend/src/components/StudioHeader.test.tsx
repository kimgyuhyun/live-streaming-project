import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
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
