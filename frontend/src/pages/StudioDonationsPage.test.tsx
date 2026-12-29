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

function respond(path: string) {
  if (path === '/api/members/me') {
    return response({ id: 1, email: 'streamer@example.test', nickname: '스트리머', role: 'STREAMER', profileImage: null })
  }
  if (path === '/api/studio/terms') return response({ agreed: true })
  if (path === '/api/studio/earnings') return response({ earnedPoints: 1600 })
  if (path === '/api/studio/donations/monthly?year=2027') {
    return response({ items: [{ month: 2, count: 1, points: 100 }, { month: 1, count: 2, points: 1500 }], hasMore: false })
  }
  if (path === '/api/studio/donations/monthly?year=2026') return response({ items: [], hasMore: false })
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
}

const fetchMock = vi.fn(respond)

async function renderStudio(path: string) {
  await router.navigate(path)
  render(
    <QueryClientProvider client={new QueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
}

async function openDetails() {
  fireEvent.click(await screen.findByRole('tab', { name: '상세내역' }))
  fireEvent.click(screen.getByRole('switch', { name: '정보 보기' }))
}

function cellsOf(row: HTMLElement) {
  return within(row).getAllByRole('cell').map((cell) => cell.textContent)
}

beforeEach(() => {
  vi.setSystemTime(new Date('2026-12-31T15:40:00Z'))
  fetchMock.mockReset().mockImplementation(respond)
  vi.stubGlobal('EventSource', FakeEventSource)
  vi.stubGlobal('fetch', fetchMock)
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

describe('StudioDonationsPage', () => {
  it('should open donation revenue from revenue management and show earned points and received donation fields in the details', async () => {
    await renderStudio('/studio')
    await screen.findByRole('heading', { name: '대시보드' })
    expect(screen.queryByRole('link', { name: '후원 수익' })).toBeNull()
    fireEvent.click(screen.getByRole('button', { name: '수익 관리' }))

    const link = screen.getByRole('link', { name: '후원 수익' })
    expect(link.getAttribute('href')).toBe('/studio/revenue/donations')
    fireEvent.click(link)
    await openDetails()

    expect(await screen.findByText('1,600P')).not.toBeNull()
    const table = screen.getByRole('table', { name: '받은 후원 내역' })
    const row = await within(table).findByRole('row', { name: /별이/ })
    expect(cellsOf(row)).toEqual([
      expect.stringContaining('00:30:00'),
      '별이',
      '300P',
      '응원해요',
    ])
  })

  it('should open on the current Korean month across the UTC year boundary', async () => {
    await renderStudio('/studio/revenue/donations')
    await openDetails()

    const year = await screen.findByRole<HTMLSelectElement>('combobox', { name: '연도' })
    const month = screen.getByRole<HTMLSelectElement>('combobox', { name: '월' })
    expect(year.value).toBe('2027')
    expect(within(year).getAllByRole('option').map((option) => option.textContent)).toEqual(['2026년', '2027년'])
    expect(month.value).toBe('1')
    expect(await screen.findByRole('cell', { name: '별이' })).not.toBeNull()
  })

  it('should append the next page using the last row and start a new list when the month changes', async () => {
    await renderStudio('/studio/revenue/donations')
    await openDetails()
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

  it('should hide the monthly counts and points until 정보 보기 is turned on', async () => {
    await renderStudio('/studio/revenue/donations')

    const row = await screen.findByRole('row', { name: /1월/ })
    expect(row.textContent).not.toMatch(/2회|1,500P/)

    fireEvent.click(screen.getByRole('switch', { name: '정보 보기' }))

    expect(cellsOf(row)).toEqual(['1월', '2회', '1,500P', '1,500P', '적립 완료'])
  })

  it('should show another year only after 조회 is pressed', async () => {
    await renderStudio('/studio/revenue/donations')
    await screen.findByRole('row', { name: /1월/ })

    fireEvent.change(screen.getByRole('combobox', { name: '연도' }), { target: { value: '2026' } })
    expect(screen.getByRole('table', { name: '2027년 월별 후원 수익' })).not.toBeNull()
    fireEvent.click(screen.getByRole('button', { name: '조회' }))

    const table = screen.getByRole('table', { name: '2026년 월별 후원 수익' })
    expect(await within(table).findByText('후원 수익이 없습니다.')).not.toBeNull()
  })

  it('should show an error instead of an empty year when the monthly totals cannot be read', async () => {
    fetchMock.mockImplementation((path: string) =>
      path.startsWith('/api/studio/donations/monthly') ? Promise.reject(new Error('offline')) : respond(path))
    await renderStudio('/studio/revenue/donations')

    expect((await screen.findByRole('alert')).textContent).toBe('후원 수익을 불러오지 못했습니다.')
    expect(screen.getByRole<HTMLButtonElement>('button', { name: '다운로드' }).disabled).toBe(true)
  })

  it('should show an error when 조회 is pressed again for the shown year and the monthly totals cannot be read', async () => {
    await renderStudio('/studio/revenue/donations')
    await screen.findByRole('row', { name: /1월/ })
    fetchMock.mockImplementation((path: string) =>
      path.startsWith('/api/studio/donations/monthly') ? Promise.reject(new Error('offline')) : respond(path))

    fireEvent.click(screen.getByRole('button', { name: '조회' }))

    expect((await screen.findByRole('alert')).textContent).toBe('후원 수익을 불러오지 못했습니다.')
    expect(screen.getByRole<HTMLButtonElement>('button', { name: '다운로드' }).disabled).toBe(true)
  })

  it('should keep the month chosen in the details when returning from the summary', async () => {
    await renderStudio('/studio/revenue/donations')
    await openDetails()
    fireEvent.change(await screen.findByRole('combobox', { name: '월' }), { target: { value: '2' } })

    fireEvent.click(screen.getByRole('tab', { name: '요약내역' }))
    fireEvent.click(screen.getByRole('tab', { name: '상세내역' }))

    expect(await screen.findByRole('cell', { name: '해님' })).not.toBeNull()
  })

  it('should download the monthly totals of the shown year as CSV', async () => {
    const create = vi.fn((_file: Blob) => 'blob:revenue')
    vi.stubGlobal('URL', class extends URL {
      static createObjectURL = create
      static revokeObjectURL = vi.fn()
    })
    let filename = ''
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      filename = this.download
    })
    await renderStudio('/studio/revenue/donations')
    await screen.findByRole('row', { name: /1월/ })

    fireEvent.click(screen.getByRole('button', { name: '다운로드' }))
    click.mockRestore()

    expect(filename).toBe('donation-revenue_2027.csv')
    const text = await new Promise((resolve) => {
      const reader = new FileReader()
      reader.onload = () => resolve(reader.result)
      reader.readAsText(create.mock.calls[0][0])
    })
    expect(text).toBe('월,후원 받은 횟수,총 후원 금액(포인트),총 후원 수익(포인트),지급 상태\r\n'
      + '2월,1,100,100,적립 완료\r\n1월,2,1500,1500,적립 완료')
  })
})
