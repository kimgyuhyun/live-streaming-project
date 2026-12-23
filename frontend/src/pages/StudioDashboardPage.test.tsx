import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Outlet, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import ChatSettingsSections from './ChatSettingsSections.tsx'
import StudioDashboardPage from './StudioDashboardPage.tsx'

vi.mock('../api/chatSettings.ts', () => ({
  fetchChatSettings: vi.fn(async () => ({ audience: 'ALL', slowModeEnabled: false, slowModeSeconds: 5 })),
  updateAudience: vi.fn(),
  updateSlowMode: vi.fn(),
}))
vi.mock('../api/chatBannedWords.ts', () => ({
  fetchBannedWords: vi.fn(async () => []), addBannedWord: vi.fn(), deleteBannedWord: vi.fn(),
}))

afterEach(cleanup)

describe('StudioDashboardPage', () => {
  it('should open the broadcast settings page when 채팅 설정 is clicked', async () => {
    render(
      <MemoryRouter initialEntries={['/studio']}>
        <Routes>
          <Route path="/studio" element={<StudioDashboardPage />} />
          <Route path="/studio/broadcast/settings" element={<p>방송 설정 화면</p>} />
        </Routes>
      </MemoryRouter>,
    )

    fireEvent.click(screen.getByText('채팅 설정'))

    expect(await screen.findByText('방송 설정 화면')).not.toBeNull()
  })

  it('should scroll to the banned word row of the settings page when 금칙어 설정 is clicked', async () => {
    // jsdom에는 scrollIntoView가 없다
    const scrolled: Element[] = []
    Element.prototype.scrollIntoView = function () { scrolled.push(this) }
    render(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter initialEntries={['/studio']}>
          <Routes>
            <Route path="/studio" element={<StudioDashboardPage />} />
            <Route element={<Outlet context={{ id: 12 }} />}>
              <Route path="/studio/broadcast/settings" element={<ChatSettingsSections />} />
            </Route>
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )

    fireEvent.click(screen.getByRole('link', { name: '금칙어 설정' }))

    const row = await screen.findByRole('group', { name: '채팅 금칙어 설정' })
    await waitFor(() => expect(scrolled).toEqual([row]))
  })
})
