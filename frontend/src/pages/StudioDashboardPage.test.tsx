import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it } from 'vitest'
import StudioDashboardPage from './StudioDashboardPage.tsx'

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
})
