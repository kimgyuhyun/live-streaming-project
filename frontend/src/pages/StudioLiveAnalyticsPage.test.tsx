import { StrictMode } from 'react'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchLiveAnalytics, type LiveAnalyticsResponse } from '../api/liveAnalytics.ts'
import StudioLiveAnalyticsPage from './StudioLiveAnalyticsPage.tsx'
import StudioVideoAnalyticsPage from './StudioVideoAnalyticsPage.tsx'

vi.mock('../api/liveAnalytics.ts', () => ({ fetchLiveAnalytics: vi.fn() }))

const request = vi.mocked(fetchLiveAnalytics)
const INITIAL_RANGE = { from: '2026-06-01', to: '2026-07-01' }
const NO_METRICS = { peakViewers: null, averageViewers: null, watchSeconds: null, chatParticipants: null }
const SAVED_METRICS = { peakViewers: 12, averageViewers: 8, watchSeconds: 1440, chatParticipants: 0 }
const RESPONSE: LiveAnalyticsResponse = {
  broadcastCount: 2,
  totalSeconds: 360180,
  donationCount: 3,
  donationPoints: 3000,
  ...NO_METRICS,
  broadcasts: [
    {
      broadcastId: 29,
      startedAt: '2026-06-06T15:00:00Z',
      endedAt: '2026-06-06T15:03:00Z',
      durationSeconds: 180,
      donationCount: 3,
      donationPoints: 3000,
      ...NO_METRICS,
    },
    {
      broadcastId: 28,
      startedAt: '2026-06-01T15:00:00Z',
      endedAt: null,
      durationSeconds: 360000,
      donationCount: 0,
      donationPoints: 0,
      ...NO_METRICS,
    },
  ],
}
const MEASURED_RESPONSE: LiveAnalyticsResponse = {
  ...RESPONSE,
  ...SAVED_METRICS,
  broadcasts: [{ ...RESPONSE.broadcasts[0], ...SAVED_METRICS }, RESPONSE.broadcasts[1]],
}
const HEADERS = [
  '영상', '재생수', '총 시청자', '최대 동시 시청자', '평균 동시 시청자',
  '총 시청 시간', '평균 시청 지속 시간', '채팅 참여', '후원',
]
const DASHES = ['-', '-', '-', '-', '-', '-', '-']
const CSV_HEADER = '시작,종료,길이,후원 건수,후원 합계(포인트),최대 동시 시청자,평균 동시 시청자,시청 시간,채팅 참여자'

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date('2026-06-30T15:01:00Z'))
  request.mockReset()
  request.mockResolvedValue(RESPONSE)
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

function downloadButton() {
  return screen.getByRole('button', { name: '다운로드' }) as HTMLButtonElement
}

function queryButton() {
  return screen.getByRole('button', { name: '조회' }) as HTMLButtonElement
}

function openDates() {
  fireEvent.click(screen.getByRole('button', { name: /^조회 기간/ }))
}

function startDate() {
  return screen.getByLabelText('시작일') as HTMLInputElement
}

function endDate() {
  return screen.getByLabelText('종료일') as HTMLInputElement
}

function liveTable() {
  return screen.getByRole('table', { name: '라이브 방송 목록' })
}

function statValue(label: string) {
  return screen.getByText(label, { selector: 'dt' }).parentElement?.querySelector('dd')?.textContent
}

function localTime(value: string) {
  return new Date(value).toLocaleString('ko-KR')
}

function watchDownload() {
  const create = vi.fn((_file: Blob) => 'blob:issue-120')
  const revoke = vi.fn()
  vi.stubGlobal('URL', class extends URL {
    static createObjectURL = create
    static revokeObjectURL = revoke
  })
  let filename = ''
  const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
    filename = this.download
  })
  return { create, revoke, click, filename: () => filename }
}

function readBytes(blob: Blob): Promise<Uint8Array> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(new Uint8Array(reader.result as ArrayBuffer))
    reader.onerror = () => reject(reader.error)
    reader.readAsArrayBuffer(blob)
  })
}

function delayedResponse() {
  let resolveResult: (response: LiveAnalyticsResponse) => void = () => { throw new Error('Promise not initialized') }
  const result = new Promise<LiveAnalyticsResponse>((resolve) => { resolveResult = resolve })
  return { result, resolve: resolveResult }
}

describe('StudioLiveAnalyticsPage', () => {
  it('should show all four total metrics and an unavailable chat percentage when the response has metrics', async () => {
    request.mockResolvedValue(MEASURED_RESPONSE)
    render(<StudioLiveAnalyticsPage />)

    await screen.findByText('총 3건')
    expect(statValue('시청 시간')).toBe('00:24:00')
    expect(statValue('최대 동시 시청자')).toBe('12명')
    expect(statValue('평균 동시 시청자')).toBe('8명')
    expect(statValue('채팅 참여자')).toBe('0명 (-)')
  })

  it('should show dashes for all four total metrics when the response metrics are null', async () => {
    render(<StudioLiveAnalyticsPage />)

    await screen.findByText('총 3건')
    expect(statValue('시청 시간')).toBe('-')
    expect(statValue('최대 동시 시청자')).toBe('-')
    expect(statValue('평균 동시 시청자')).toBe('-')
    expect(statValue('채팅 참여자')).toBe('-')
  })

  it('should show four values or four dashes for each broadcast when rows have metrics and nulls', async () => {
    request.mockResolvedValue(MEASURED_RESPONSE)
    render(<StudioLiveAnalyticsPage />)

    await screen.findByText('총 3건')
    const [, ended, ongoing] = within(liveTable()).getAllByRole('row')
    const cells = (row: HTMLElement) => within(row).getAllByRole('cell')
    expect([3, 4, 5, 7].map((column) => cells(ended)[column].textContent)).toEqual(['12', '8', '00:24:00', '0'])
    expect([3, 4, 5, 7].map((column) => cells(ongoing)[column].textContent)).toEqual(['-', '-', '-', '-'])
  })

  it('should download all four metric columns and empty null cells when CSV download is clicked', async () => {
    request.mockResolvedValue(MEASURED_RESPONSE)
    const download = watchDownload()
    render(<StudioLiveAnalyticsPage />)

    await screen.findByText('총 3건')
    fireEvent.click(downloadButton())

    expect(download.click).toHaveBeenCalledTimes(1)
    const blob = download.create.mock.calls[0][0]
    expect(new TextDecoder().decode(await readBytes(blob))).toBe([
      CSV_HEADER,
      '2026-06-06T15:00:00Z,2026-06-06T15:03:00Z,00:03:00,3,3000,12,8,00:24:00,0',
      '2026-06-01T15:00:00Z,진행 중,100:00:00,0,0,,,,',
    ].join('\r\n'))
  })

  it('should keep playback unique viewers and retention placeholders when the live analytics response is displayed', async () => {
    request.mockResolvedValue(MEASURED_RESPONSE)
    render(<StudioLiveAnalyticsPage />)

    await screen.findByText('총 3건')
    expect(statValue('재생수')).toBe('0회')
    expect(statValue('시청자수')).toBe('0명')
    expect(statValue('평균 시청 지속률')).toBe('0%')
    const [header, ...rows] = within(liveTable()).getAllByRole('row')
    const columns = [1, 2, 6]
    const headings = within(header).getAllByRole('columnheader')
    expect(columns.map((column) => headings[column].textContent)).toEqual(['재생수', '총 시청자', '평균 시청 지속 시간'])
    for (const row of rows) {
      const cells = within(row).getAllByRole('cell')
      expect(columns.map((column) => cells[column].textContent)).toEqual(['-', '-', '-'])
    }
  })

  it('should load the default 31 Korean dates and render the returned totals', async () => {
    render(<StrictMode><StudioLiveAnalyticsPage /></StrictMode>)

    await screen.findByText('총 3건')
    expect(request).toHaveBeenCalledExactlyOnceWith(INITIAL_RANGE, expect.any(AbortSignal))
    expect(screen.getByText('진행한 라이브').parentElement?.querySelector('dd')?.textContent).toBe('2개')
    expect(screen.getByText('라이브 시간').parentElement?.querySelector('dd')?.textContent).toBe('100:03:00')
    expect(screen.getByText('총 3건').closest('dt')?.parentElement?.querySelector('dd')?.textContent).toBe('3,000포인트')
  })

  it('should render each broadcast time and donation while leaving viewer columns as dashes', async () => {
    render(<StudioLiveAnalyticsPage />)

    await screen.findByText('총 3건')
    const rows = within(liveTable()).getAllByRole('row').slice(1)
    expect(rows).toHaveLength(2)
    const cells = rows.map((row) => within(row).getAllByRole('cell').map((cell) => cell.textContent))
    expect(cells).toEqual([
      [`${localTime('2026-06-06T15:00:00Z')} ~ ${localTime('2026-06-06T15:03:00Z')}00:03:00`, ...DASHES, '3건 · 3,000포인트'],
      [`${localTime('2026-06-01T15:00:00Z')} ~ 진행 중100:00:00`, ...DASHES, '0건 · 0포인트'],
    ])
  })

  it('should show the ongoing label for a broadcast without an end', async () => {
    render(<StudioLiveAnalyticsPage />)

    await screen.findByText('총 3건')
    const [, , ongoing] = within(liveTable()).getAllByRole('row')
    expect(within(ongoing).getAllByRole('cell')[0].textContent).toContain(' ~ 진행 중')
  })

  it('should keep the loaded request and download range when the draft range changes', async () => {
    const download = watchDownload()
    render(<StudioLiveAnalyticsPage />)
    await screen.findByText('총 3건')

    openDates()
    fireEvent.change(startDate(), { target: { value: '2026-05-15' } })
    expect(startDate().value).toBe('2026-05-15')
    expect(request).toHaveBeenCalledTimes(1)
    fireEvent.click(downloadButton())
    expect(download.filename()).toBe('live-analytics_2026-06-01_2026-07-01.csv')
  })

  it('should request the edited dates when the query button is clicked', async () => {
    render(<StudioLiveAnalyticsPage />)
    await screen.findByText('총 3건')

    openDates()
    fireEvent.change(startDate(), { target: { value: '2026-04-03' } })
    fireEvent.click(queryButton())

    await waitFor(() => expect(request).toHaveBeenNthCalledWith(
      2, { from: '2026-04-03', to: '2026-07-01' }, expect.any(AbortSignal),
    ))
  })

  it('should set the start minimum to 89 days before the end and prevent an earlier query', async () => {
    render(<StudioLiveAnalyticsPage />)
    openDates()

    expect(startDate().min).toBe('2026-04-03')
    fireEvent.change(startDate(), { target: { value: '2026-04-02' } })
    expect(queryButton().disabled).toBe(true)
    fireEvent.click(queryButton())
    await waitFor(() => expect(request).toHaveBeenCalledTimes(1))
  })

  it('should download a BOM-prefixed CSV with the response rows and the loaded range in the filename', async () => {
    const download = watchDownload()
    render(<StudioLiveAnalyticsPage />)
    await screen.findByText('총 3건')

    fireEvent.click(downloadButton())

    expect(download.click).toHaveBeenCalledTimes(1)
    expect(download.filename()).toBe('live-analytics_2026-06-01_2026-07-01.csv')
    const blob = download.create.mock.calls[0][0]
    expect(Array.from((await readBytes(blob)).slice(0, 3))).toEqual([0xef, 0xbb, 0xbf])
    expect(new TextDecoder().decode(await readBytes(blob))).toBe([
      CSV_HEADER,
      '2026-06-06T15:00:00Z,2026-06-06T15:03:00Z,00:03:00,3,3000,,,,',
      '2026-06-01T15:00:00Z,진행 중,100:00:00,0,0,,,,',
    ].join('\r\n'))
  })

  it('should show the empty message and download a header-only CSV when no broadcasts are returned', async () => {
    const download = watchDownload()
    request.mockResolvedValue({
      broadcastCount: 0, totalSeconds: 0, donationCount: 0, donationPoints: 0, broadcasts: [], ...NO_METRICS,
    })
    render(<StudioLiveAnalyticsPage />)

    await waitFor(() => expect(downloadButton().disabled).toBe(false))
    expect(within(liveTable()).getByText('라이브 방송이 없습니다.')).toBeDefined()
    fireEvent.click(downloadButton())

    const blob = download.create.mock.calls[0][0]
    expect(new TextDecoder().decode(await readBytes(blob))).toBe(CSV_HEADER)
  })

  it('should disable download until a response has arrived', async () => {
    const pending = delayedResponse()
    request.mockReturnValue(pending.result)
    render(<StudioLiveAnalyticsPage />)

    await waitFor(() => expect(request).toHaveBeenCalledTimes(1))
    expect(downloadButton().disabled).toBe(true)
    await act(async () => { pending.resolve(RESPONSE) })
    expect(downloadButton().disabled).toBe(false)
  })

  it('should retain the viewer metrics labels and placeholder values', () => {
    render(<StudioLiveAnalyticsPage />)

    const placeholders = [
      ['재생수', '0회'],
      ['시청자수', '0명'],
      ['시청 시간', '00:00:00'],
      ['최대 동시 시청자', '0명'],
      ['평균 동시 시청자', '0명'],
      ['평균 시청 지속률', '0%'],
      ['채팅 참여자', '0명 (0%)'],
    ]
    const values = screen.getAllByRole('term')
    for (const [label, value] of placeholders) {
      expect(values.find((term) => term.textContent === label)?.parentElement?.querySelector('dd')?.textContent).toBe(value)
    }
    expect(within(liveTable()).getAllByRole('columnheader').map((column) => column.textContent)).toEqual(HEADERS)
  })

  it('should send no new live analytics request after a period edit settles without submitting', async () => {
    render(<StudioLiveAnalyticsPage />)
    await screen.findByText('총 3건')
    openDates()

    await act(async () => {
      fireEvent.change(startDate(), { target: { value: '2026-05-15' } })
      await Promise.resolve()
    })

    expect(startDate().value).toBe('2026-05-15')
    expect(request).toHaveBeenCalledTimes(1)
  })

  it('should allow querying with the start date one day after the minimum', async () => {
    render(<StudioLiveAnalyticsPage />)
    await screen.findByText('총 3건')
    openDates()

    fireEvent.change(startDate(), { target: { value: '2026-04-04' } })
    fireEvent.click(queryButton())

    await waitFor(() => expect(request).toHaveBeenNthCalledWith(
      2, { from: '2026-04-04', to: '2026-07-01' }, expect.any(AbortSignal),
    ))
  })

  it.each([
    ['day', ['2026-06-02', '2026-06-20']],
    ['month', ['2026-01-20', '2026-06-20']],
    ['year', ['0002-06-20', '0020-06-20', '0202-06-20', '2026-06-20']],
  ])('should keep the chosen start date when typing the end %s passes through earlier dates', async (_, typed) => {
    render(<StudioLiveAnalyticsPage />)
    await screen.findByText('총 3건')
    openDates()
    fireEvent.change(startDate(), { target: { value: '2026-06-10' } })

    fireEvent.focus(endDate())
    for (const value of typed) fireEvent.change(endDate(), { target: { value } })
    fireEvent.click(queryButton())

    await waitFor(() => expect(request).toHaveBeenNthCalledWith(
      2, { from: '2026-06-10', to: '2026-06-20' }, expect.any(AbortSignal),
    ))
  })

  it('should fit the start date to the end date when querying right after the end date is entered', async () => {
    render(<StudioLiveAnalyticsPage />)
    await screen.findByText('총 3건')
    openDates()
    fireEvent.change(startDate(), { target: { value: '2026-06-10' } })

    fireEvent.focus(endDate())
    fireEvent.change(endDate(), { target: { value: '2026-06-02' } })
    fireEvent.click(queryButton())

    await waitFor(() => expect(request).toHaveBeenNthCalledWith(
      2, { from: '2026-06-02', to: '2026-06-02' }, expect.any(AbortSignal),
    ))
  })

  it('should limit the range to 90 days from the latest start date when the end date is edited again', async () => {
    render(<StudioLiveAnalyticsPage />)
    await screen.findByText('총 3건')
    openDates()
    fireEvent.focus(endDate())
    fireEvent.change(endDate(), { target: { value: '2026-06-20' } })
    fireEvent.blur(endDate())
    fireEvent.change(startDate(), { target: { value: '2026-03-25' } })

    fireEvent.focus(endDate())
    fireEvent.change(endDate(), { target: { value: '2026-07-01' } })
    fireEvent.click(queryButton())

    await waitFor(() => expect(request).toHaveBeenNthCalledWith(
      2, { from: '2026-04-03', to: '2026-07-01' }, expect.any(AbortSignal),
    ))
  })

  it('should preserve the last valid period when a five-digit end year is entered', async () => {
    render(<StudioLiveAnalyticsPage />)
    await screen.findByText('총 3건')
    openDates()
    const endDate = screen.getByLabelText('종료일') as HTMLInputElement
    const errors: unknown[] = []
    function rememberError(event: ErrorEvent) {
      errors.push(event.error)
      event.preventDefault()
    }
    window.addEventListener('error', rememberError)

    try {
      await act(async () => {
        fireEvent.change(endDate, { target: { value: '10000-01-01' } })
      })
    } finally {
      window.removeEventListener('error', rememberError)
    }

    expect(errors).toEqual([])
    expect(endDate.value).toBe('2026-07-01')
    expect(startDate().min).toBe('2026-04-03')
    fireEvent.click(queryButton())
    await waitFor(() => expect(request).toHaveBeenNthCalledWith(2, INITIAL_RANGE, expect.any(AbortSignal)))
  })

  it('should not request a five-digit start year even when its text sorts inside a cross-year range', async () => {
    render(<StudioLiveAnalyticsPage />)
    await screen.findByText('총 3건')
    openDates()
    fireEvent.change(screen.getByLabelText('종료일'), { target: { value: '2026-01-31' } })
    fireEvent.change(startDate(), { target: { value: '2025-12-01' } })
    expect(startDate().min).toBe('2025-11-03')
    expect(startDate().value).toBe('2025-12-01')

    await act(async () => {
      fireEvent.change(startDate(), { target: { value: '20250-12-01' } })
      fireEvent.click(queryButton())
      await Promise.resolve()
    })

    expect(request).not.toHaveBeenCalledWith(
      { from: '20250-12-01', to: '2026-01-31' }, expect.any(AbortSignal),
    )
  })

  it('should retain the latest requested result when an earlier response arrives later', async () => {
    const earlier = delayedResponse()
    const latest = delayedResponse()
    render(<StudioLiveAnalyticsPage />)
    await screen.findByText('총 3건')

    request.mockReturnValueOnce(earlier.result).mockReturnValueOnce(latest.result)
    openDates()
    fireEvent.change(startDate(), { target: { value: '2026-05-15' } })
    fireEvent.click(queryButton())
    await waitFor(() => expect(request).toHaveBeenCalledTimes(2))

    fireEvent.change(startDate(), { target: { value: '2026-05-16' } })
    fireEvent.click(queryButton())
    await waitFor(() => expect(request).toHaveBeenCalledTimes(3))

    await act(async () => { latest.resolve({ ...RESPONSE, donationCount: 6 }) })
    expect(screen.getByText('총 6건')).toBeDefined()
    await act(async () => { earlier.resolve({ ...RESPONSE, donationCount: 4 }) })
    expect(screen.getByText('총 6건')).toBeDefined()
  })
})

describe('StudioVideoAnalyticsPage', () => {
  it('should not fetch live analytics when querying video analytics', async () => {
    render(<StudioVideoAnalyticsPage />)

    expect(screen.getByRole('heading', { name: '동영상 분석' })).toBeDefined()
    await act(async () => { fireEvent.click(queryButton()) })

    expect(request).not.toHaveBeenCalled()
    expect(screen.getByText('동영상이 없습니다.')).toBeDefined()
  })
})
