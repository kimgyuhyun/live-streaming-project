import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { createMemoryRouter, Outlet, RouterProvider } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { currentHistoryMonth } from './historyDates.ts'
import StudioSettlementsPage from './StudioSettlementsPage.tsx'

function renderPage() {
  const router = createMemoryRouter([
    { element: <Outlet context={{ id: 1, role: 'STREAMER' }} />, children: [{ index: true, element: <StudioSettlementsPage /> }] },
  ])
  render(<RouterProvider router={router} />)
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe('StudioSettlementsPage', () => {
  it('should hide the total settlement until 정보 보기 is turned on', () => {
    renderPage()
    expect(screen.queryByText('0원')).toBeNull()

    fireEvent.click(screen.getByRole('switch', { name: '정보 보기' }))

    expect(screen.getByText('0원')).not.toBeNull()
    expect(screen.getByText('정산 내역이 없습니다.')).not.toBeNull()
  })

  it('should show the selected year only after 조회 is pressed', () => {
    const { year } = currentHistoryMonth()
    renderPage()

    fireEvent.change(screen.getByRole('combobox', { name: '연도' }), { target: { value: String(year - 1) } })
    expect(screen.getByRole('table', { name: `${year}년 정산 내역` })).not.toBeNull()
    fireEvent.click(screen.getByRole('button', { name: '조회' }))

    expect(screen.getByRole('table', { name: `${year - 1}년 정산 내역` })).not.toBeNull()
  })

  it('should open the print window when 인쇄 is pressed', () => {
    const print = vi.fn()
    vi.stubGlobal('print', print)
    renderPage()

    fireEvent.click(screen.getByRole('button', { name: '인쇄' }))

    expect(print).toHaveBeenCalledOnce()
  })
})
