import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { RouterProvider } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { FakeEventSource } from '../components/fakeEventSource.ts'
import { router } from '../router.tsx'

vi.mock('./StudioDashboardPage.tsx', () => ({ default: () => <h1>대시보드</h1> }))

const newest = {
  id: 22,
  donatedAt: '2026-12-31T15:30:00Z',
  donorNickname: '별이',
  amount: 300,
  message: '응원해요',
}

const older = { ...newest, id: 20, donorNickname: '달이', amount: 200, message: null }
const february = { ...newest, id: 8, donatedAt: '2027-02-01T15:30:00Z', donorNickname: '해님', amount: 100 }

function response(body: unknown) {
  return Promise.resolve(Response.json(body))
}

const fetchMock = vi.fn((path: string) => {
  if (path === '/api/members/me') {
    return response({ id: 1, email: 'streamer@example.test', nickname: '스트리머', role: 'STREAMER', profileImage: null })
  }
  if (path === '/api/studio/terms') return response({ agreed: true })
  if (path === '/api/studio/earnings') return response({ earnedPoints: 1600 })
  if (path === '/api/studio/donations?year=2027&month=1') {
    return response({ items: [newest], hasMore: true })
  }
  if (path === '/api/studio/donations?year=2027&month=1&beforeId=22') {
    return response({ items: [older], hasMore: false })
  }
  if (path === '/api/studio/donations?year=2027&month=2') {
    return response({ items: [february], hasMore: false })
  }
  return Promise.reject(new Error(`Unexpected URL: ${path}`))
})

async function renderStudio(path: string) {
  await router.navigate(path)
  render(
    <QueryClientProvider client={new QueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  vi.setSystemTime(new Date('2026-12-31T15:40:00Z'))
  fetchMock.mockClear()
  vi.stubGlobal('EventSource', FakeEventSource)
  vi.stubGlobal('fetch', fetchMock)
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

describe('StudioDonationsPage', () => {
  it('should open donation history from revenue management and show earned points and received donation fields', async () => {
    await renderStudio('/studio')
    await screen.findByRole('heading', { name: '대시보드' })
    expect(screen.queryByRole('link', { name: '후원 내역' })).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: '수익 관리' }))

    const link = screen.getByRole('link', { name: '후원 내역' })
    expect(link.getAttribute('href')).toBe('/studio/revenue/donations')
    fireEvent.click(link)

    expect(await screen.findByText('1,600P')).not.toBeNull()
    const table = screen.getByRole('table', { name: '받은 후원 내역' })
    const row = await within(table).findByRole('row', { name: /별이/ })
    expect(within(row).getAllByRole('cell').map((cell) => cell.textContent)).toEqual([
      expect.stringContaining('00:30:00'),
      '별이',
      '300P',
      '응원해요',
    ])
  })

  it('should open on the current Korean month across the UTC year boundary', async () => {
    await renderStudio('/studio/revenue/donations')

    const year = await screen.findByRole<HTMLSelectElement>('combobox', { name: '연도' })
    const month = screen.getByRole<HTMLSelectElement>('combobox', { name: '월' })
    expect(year.value).toBe('2027')
    expect(within(year).getAllByRole('option').map((option) => option.textContent)).toEqual(['2026년', '2027년'])
    expect(month.value).toBe('1')
    expect(await screen.findByRole('cell', { name: '별이' })).not.toBeNull()
  })

  it('should append the next page using the last row and start a new list when the month changes', async () => {
    await renderStudio('/studio/revenue/donations')
    expect(await screen.findByRole('cell', { name: '별이' })).not.toBeNull()

    fireEvent.click(screen.getByRole('button', { name: '더 보기' }))

    const secondRow = await screen.findByRole('row', { name: /달이/ })
    expect(within(secondRow).getByRole('cell', { name: '-' })).not.toBeNull()
    expect(screen.getByRole('cell', { name: '별이' })).not.toBeNull()
    expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull()

    fireEvent.change(screen.getByRole('combobox', { name: '월' }), { target: { value: '2' } })

    expect(await screen.findByRole('cell', { name: '해님' })).not.toBeNull()
    expect(screen.queryByRole('cell', { name: '별이' })).toBeNull()
    expect(screen.queryByRole('cell', { name: '달이' })).toBeNull()
    expect(screen.getByText('1,600P')).not.toBeNull()
  })
})
