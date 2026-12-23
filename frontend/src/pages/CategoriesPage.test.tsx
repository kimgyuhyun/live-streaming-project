import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchLiveCategories, type LiveCategory } from '../api/broadcasts.ts'
import { fetchCategories, type Category } from '../api/categories.ts'
import { ApiError } from '../api/client.ts'
import CategoriesPage from './CategoriesPage.tsx'

vi.mock('../api/broadcasts.ts', () => ({ fetchLiveCategories: vi.fn() }))
vi.mock('../api/categories.ts', () => ({ fetchCategories: vi.fn() }))

const fetchCategoriesMock = vi.mocked(fetchCategories)
const fetchLiveCategoriesMock = vi.mocked(fetchLiveCategories)

const NAMES_FAILED = '카테고리를 불러오지 못했습니다.'
const NUMBERS_FAILED = '카테고리 숫자를 불러오지 못했습니다'

// 정해진 순서의 52개. ID는 거꾸로 매겨 ID 순서와 구별하고, 공부(50)가 음악(44)보다 앞이라 인기순과도 다르다
const NAMES: Category[] = Array.from({ length: 52 }, (_, index) => {
  const id = 52 - index
  return { id, name: id === 44 ? '음악' : id === 50 ? '공부' : `이름${id}` }
})
const NAME_ROWS = NAMES.map(({ name }) => name)
const OTHER_ROWS = NAME_ROWS.filter((name) => name !== '음악' && name !== '공부')

const LIVE: LiveCategory[] = [
  { categoryId: 44, name: '음악', viewerCount: 7, liveCount: 2 },
  { categoryId: 50, name: '공부', viewerCount: 3, liveCount: 1 },
]
const LIVE_ROWS = ['음악7명라이브 2개', '공부3명라이브 1개', ...OTHER_ROWS]

function renderPage(client = new QueryClient()) {
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <CategoriesPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

function rows() {
  return screen.queryAllByRole('listitem').map((row) => row.textContent)
}

function hrefs() {
  return screen.getAllByRole('link').map((link) => link.getAttribute('href'))
}

function alerts() {
  return screen.queryAllByRole('alert').map((alert) => alert.textContent)
}

function retryButton() {
  return screen.getByRole<HTMLButtonElement>('button', { name: '다시 시도' })
}

// 화면에 있는 글자가 제목뿐인지 본다
function expectOnlyTitle() {
  expect(document.body.textContent).toBe('카테고리')
}

function advance(ms: number) {
  return act(() => vi.advanceTimersByTimeAsync(ms))
}

// 화면을 열고 100ms 뒤를 본다. 바로 끝나는 응답은 모두 그려져 있다
function openPage(client?: QueryClient) {
  renderPage(client)
  return advance(100)
}

function clickRetry() {
  fireEvent.click(retryButton())
  return advance(100)
}

// ms 뒤에 값을 준다. 진짜 fetch처럼 신호가 끊기면 실패한다
function numbersAfter(ms: number, categories: LiveCategory[] = LIVE) {
  fetchLiveCategoriesMock.mockImplementationOnce(
    (signal) =>
      new Promise((resolve, reject) => {
        signal?.addEventListener('abort', () => reject(signal.reason))
        setTimeout(() => resolve(categories), ms)
      }),
  )
}

function namesAfter(ms: number) {
  fetchCategoriesMock.mockImplementationOnce(() => new Promise((resolve) => setTimeout(() => resolve(NAMES), ms)))
}

beforeEach(() => {
  fetchCategoriesMock.mockReset().mockResolvedValue([
    { id: 27, name: 'VRChat' },
    { id: 1, name: '리그 오브 레전드' },
  ])
  fetchLiveCategoriesMock.mockReset().mockResolvedValue([])
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
})

describe('CategoriesPage', () => {
  it('should list the categories in server order, each linking to the lives of that category', async () => {
    renderPage()
    await screen.findByText('VRChat')

    const links = screen.getAllByRole('link').map((link) => [link.textContent, link.getAttribute('href')])
    expect(links).toEqual([
      ['VRChat', '/lives?categoryId=27'],
      ['리그 오브 레전드', '/lives?categoryId=1'],
    ])
  })

  it('should show an error and load the list again when 다시 시도 is clicked after a failure', async () => {
    fetchCategoriesMock.mockRejectedValueOnce(new Error('실패'))
    renderPage()

    expect((await screen.findByRole('alert')).textContent).toBe('카테고리를 불러오지 못했습니다.')
    fireEvent.click(screen.getByRole('button', { name: '다시 시도' }))

    expect(await screen.findByRole('link', { name: 'VRChat' })).not.toBeNull()
    expect(screen.queryByRole('alert')).toBeNull()
    expect(fetchCategoriesMock).toHaveBeenCalledTimes(2)
  })

  describe('카테고리 숫자', () => {
    beforeEach(() => {
      vi.useFakeTimers()
      fetchCategoriesMock.mockResolvedValue(NAMES)
      fetchLiveCategoriesMock.mockResolvedValue(LIVE)
    })

    it('should list the live categories in server order with viewers and live counts and then the other 50 by name only when two of 52 categories are live', async () => {
      await openPage()

      expect(OTHER_ROWS).toHaveLength(50)
      expect(rows()).toEqual(LIVE_ROWS)
    })

    it('should link all 52 categories to the lives of that category when two of them are live', async () => {
      await openPage()

      const others = NAMES.filter(({ id }) => id !== 44 && id !== 50)
      expect(hrefs()).toEqual([
        '/lives?categoryId=44',
        '/lives?categoryId=50',
        ...others.map(({ id }) => `/lives?categoryId=${id}`),
      ])
    })

    it('should draw the previous order right away and replace it when new numbers arrive after the page is opened again', async () => {
      const client = new QueryClient()
      await openPage(client)
      cleanup()
      numbersAfter(1_000, [{ categoryId: 50, name: '공부', viewerCount: 9, liveCount: 4 }])

      renderPage(client)

      expect(rows()).toEqual(LIVE_ROWS)
      await advance(900)
      expect(rows()).toEqual(LIVE_ROWS)
      await advance(200)
      expect(rows()).toEqual(['공부9명라이브 4개', ...NAME_ROWS.filter((name) => name !== '공부')])
    })

    it('should shorten the viewers and group the live count when the numbers are large', async () => {
      fetchLiveCategoriesMock.mockResolvedValue([
        { categoryId: 44, name: '음악', viewerCount: 28_310, liveCount: 1_171 },
      ])
      await openPage()

      expect(rows()[0]).toBe('음악2.8만명라이브 1,171개')
    })

    it('should show only the title until the numbers arrive when the names arrived first', async () => {
      numbersAfter(1_000)
      await openPage()

      expect(fetchCategoriesMock).toHaveResolvedTimes(1)
      expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(1)
      expectOnlyTitle()
      await advance(1_000)
      expect(rows()).toEqual(LIVE_ROWS)
    })

    it('should show only the title until the names arrive when the numbers arrived first', async () => {
      namesAfter(1_000)
      await openPage()

      expect(fetchLiveCategoriesMock).toHaveResolvedTimes(1)
      expectOnlyTitle()
      await advance(1_000)
      expect(rows()).toEqual(LIVE_ROWS)
    })

    it('should show only the title until the names arrive when the numbers failed first', async () => {
      namesAfter(1_000)
      fetchLiveCategoriesMock.mockRejectedValue(new ApiError(503, null))
      await openPage()

      expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(1)
      expectOnlyTitle()
      await advance(1_000)
      expect(alerts()).toEqual([NUMBERS_FAILED])
      expect(rows()).toEqual(NAME_ROWS)
    })

    it('should show only the title until the numbers arrive when the page is opened again after the numbers failed', async () => {
      const client = new QueryClient()
      fetchLiveCategoriesMock.mockRejectedValueOnce(new ApiError(503, null))
      await openPage(client)
      expect(alerts()).toEqual([NUMBERS_FAILED])
      cleanup()
      numbersAfter(1_000)

      renderPage(client)

      expectOnlyTitle()
      await advance(900)
      expectOnlyTitle()
      await advance(200)
      expect(rows()).toEqual(LIVE_ROWS)
      expect(alerts()).toEqual([])
    })

    it('should list the live categories first with only live counts when viewerCount is missing', async () => {
      fetchLiveCategoriesMock.mockResolvedValue([
        { categoryId: 44, name: '음악', liveCount: 2 },
        { categoryId: 50, name: '공부', liveCount: 1 },
      ])
      await openPage()

      expect(rows()).toEqual(['음악라이브 2개', '공부라이브 1개', ...OTHER_ROWS])
    })

    it('should show 0명 when viewerCount is 0', async () => {
      fetchLiveCategoriesMock.mockResolvedValue([{ categoryId: 44, name: '음악', viewerCount: 0, liveCount: 1 }])
      await openPage()

      expect(rows()[0]).toBe('음악0명라이브 1개')
    })

    it('should show only the 52 names when no category is live', async () => {
      fetchLiveCategoriesMock.mockResolvedValue([])
      await openPage()

      expect(fetchLiveCategoriesMock).toHaveResolvedTimes(1)
      expect(rows()).toEqual(NAME_ROWS)
      expect(alerts()).toEqual([])
    })

    it('should show the numbers when they arrive at 2,999 ms', async () => {
      numbersAfter(2_999)
      renderPage()

      await advance(3_100)

      expect(rows()).toEqual(LIVE_ROWS)
      expect(alerts()).toEqual([])
    })

    it('should show the notice above the 52 linked names when the numbers fail with 503', async () => {
      fetchLiveCategoriesMock.mockRejectedValue(new ApiError(503, null))
      await openPage()

      expect(alerts()).toEqual([NUMBERS_FAILED])
      expect(retryButton().disabled).toBe(false)
      expect(rows()).toEqual(NAME_ROWS)
      expect(hrefs()).toEqual(NAMES.map(({ id }) => `/lives?categoryId=${id}`))
      const position = screen.getByRole('alert').compareDocumentPosition(screen.getByRole('list'))
      expect(position).toBe(Node.DOCUMENT_POSITION_FOLLOWING)
    })

    it('should show the notice and the 52 names when the numbers do not arrive in 3,000 ms', async () => {
      numbersAfter(60_000)
      renderPage()

      await advance(2_999)
      expectOnlyTitle()
      await advance(10)

      expect(alerts()).toEqual([NUMBERS_FAILED])
      expect(rows()).toEqual(NAME_ROWS)
    })

    it('should keep the names and the notice and disable 다시 시도 when the numbers are requested again', async () => {
      fetchLiveCategoriesMock.mockRejectedValueOnce(new ApiError(503, null))
      await openPage()
      numbersAfter(1_000)

      await clickRetry()

      expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(2)
      expect(rows()).toEqual(NAME_ROWS)
      expect(alerts()).toEqual([NUMBERS_FAILED])
      expect(retryButton().disabled).toBe(true)
    })

    it('should show the live categories first and remove the notice when the numbers retry succeeds', async () => {
      fetchLiveCategoriesMock.mockRejectedValueOnce(new ApiError(503, null))
      await openPage()

      await clickRetry()

      expect(rows()).toEqual(LIVE_ROWS)
      expect(alerts()).toEqual([])
    })

    it('should keep the previous numbers and add the notice when new numbers fail after the page is opened again', async () => {
      const client = new QueryClient()
      await openPage(client)
      cleanup()
      fetchLiveCategoriesMock.mockRejectedValue(new ApiError(503, null))

      await openPage(client)

      expect(rows()).toEqual(LIVE_ROWS)
      expect(alerts()).toEqual([NUMBERS_FAILED])
    })

    it('should show only the names failure when the names fail and the numbers arrive', async () => {
      fetchCategoriesMock.mockRejectedValue(new ApiError(500, null))
      await openPage()

      expect(fetchLiveCategoriesMock).toHaveResolvedTimes(1)
      expect(document.body.textContent).toBe(`카테고리${NAMES_FAILED}다시 시도`)
    })

    it('should request only the names again when 다시 시도 is clicked and the numbers had arrived', async () => {
      fetchCategoriesMock.mockRejectedValueOnce(new ApiError(500, null))
      await openPage()

      await clickRetry()

      expect(rows()).toEqual(LIVE_ROWS)
      expect(fetchCategoriesMock).toHaveBeenCalledTimes(2)
      expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(1)
    })

    it('should show one failure and one 다시 시도 when both requests fail', async () => {
      fetchCategoriesMock.mockRejectedValue(new ApiError(500, null))
      fetchLiveCategoriesMock.mockRejectedValue(new ApiError(503, null))
      await openPage()

      expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(1)
      expect(document.body.textContent).toBe(`카테고리${NAMES_FAILED}다시 시도`)
    })

    it('should request the names and the numbers once more each when 다시 시도 is clicked after both failed', async () => {
      fetchCategoriesMock.mockRejectedValueOnce(new ApiError(500, null))
      fetchLiveCategoriesMock.mockRejectedValueOnce(new ApiError(503, null))
      await openPage()

      await clickRetry()

      expect(fetchCategoriesMock).toHaveBeenCalledTimes(2)
      expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(2)
      expect(rows()).toEqual(LIVE_ROWS)
      expect(alerts()).toEqual([])
    })

    it('should show only the title until the numbers arrive when the names arrive first after both are retried', async () => {
      fetchCategoriesMock.mockRejectedValueOnce(new ApiError(500, null))
      fetchLiveCategoriesMock.mockRejectedValueOnce(new ApiError(503, null))
      await openPage()
      numbersAfter(1_000)

      await clickRetry()

      expect(fetchCategoriesMock).toHaveResolvedTimes(1)
      expectOnlyTitle()
      await advance(1_000)
      expect(rows()).toEqual(LIVE_ROWS)
    })
  })
})
