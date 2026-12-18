import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchCategories } from '../api/categories.ts'
import { fetchBroadcastExplore, fetchBroadcasts, type BroadcastItem } from '../api/broadcasts.ts'
import LivesPage from './LivesPage.tsx'

vi.mock('../api/categories.ts', () => ({ fetchCategories: vi.fn(async () => []) }))
vi.mock('../api/broadcasts.ts', () => ({ fetchBroadcasts: vi.fn(), fetchBroadcastExplore: vi.fn() }))

const fetchBroadcastsMock = vi.mocked(fetchBroadcasts)

function item(broadcastId: number, title: string, viewerCount: number): BroadcastItem {
  return {
    broadcastId,
    channelId: 100 + broadcastId,
    channelName: `채널${broadcastId}`,
    title,
    viewerCount,
    startedAt: '2026-11-29T10:00:00',
    category: null,
    tags: [],
  }
}

beforeEach(() => {
  fetchBroadcastsMock.mockReset()
})

afterEach(cleanup)

describe('LivesPage', () => {
  it('API가 준 방송이 시청자순 그대로 카드로 보인다', async () => {
    fetchBroadcastsMock.mockResolvedValue({
      snapshot: 7,
      items: [item(1, '많이 보는 방송', 900), item(2, '중간 방송', 300), item(3, '적게 보는 방송', 10)],
      hasMore: false,
    })
    render(
      <MemoryRouter>
        <LivesPage />
      </MemoryRouter>,
    )

    const panel = screen.getByRole('tabpanel', { name: '라이브' })
    await within(panel).findByText('많이 보는 방송')
    const titles = within(panel)
      .getAllByRole('article')
      .map((card) => within(card).getByRole('heading').textContent)

    expect(titles).toEqual(['많이 보는 방송', '중간 방송', '적게 보는 방송'])
  })
})

const explore = vi.mocked(fetchBroadcastExplore)
const categories = vi.mocked(fetchCategories)
const all = item(1, '미지정 방송', 100)
const game = { ...item(2, '게임 방송', 90), category: { id: 1, name: '게임' }, tags: ['솔랭'] }
const empty = '지금 방송 중인 채널이 없습니다'

function page(items: BroadcastItem[], nextCursor: string | null = null, snapshot = 7) {
  return { snapshot, items, hasMore: nextCursor !== null, nextCursor }
}

function choose(id: string) {
  fireEvent.change(screen.getByRole('combobox', { name: '카테고리' }), { target: { value: id } })
}

function enter(tag: string) {
  const input = screen.getByRole('textbox', { name: '태그' })
  fireEvent.change(input, { target: { value: tag } })
  fireEvent.keyDown(input, { key: 'Enter', code: 'Enter' })
}

function click(name: string) {
  fireEvent.click(screen.getByRole('button', { name }))
}

async function open() {
  render(
    <MemoryRouter>
      <Routes>
        <Route path="/" element={<LivesPage />} />
        <Route path="/channels/102" element={<p>채널 도착</p>} />
      </Routes>
    </MemoryRouter>,
  )
  await screen.findByText(all.title)
}

const valid = ['롤', 'Ab', '한글123456789012', '게임1234567890123', 'Solo']

async function selectTags(count: number) {
  await open()
  for (const tag of valid.slice(0, count)) enter(` ${tag} `)
  await screen.findByText(game.title)
  expect(explore.mock.calls.at(-1)?.[0].tags).toEqual(valid.slice(0, count))
  for (const tag of valid.slice(0, count)) expect(screen.getByRole('button', { name: tag + ' 해제' })).toBeTruthy()
}

describe('LivesPage filters', () => {
  beforeEach(() => {
    fetchBroadcastsMock.mockResolvedValue(page([all, game]))
    categories.mockReset().mockResolvedValue([{ id: 1, name: '게임' }, { id: 2, name: '음악' }])
    explore.mockReset().mockResolvedValue(page([game]))
  })

  it('should use the default list including uncategorized cards on entry and reset when switching from all to one category and back', async () => {
    await open()
    expect(fetchBroadcastsMock.mock.calls).toEqual([[]])
    expect(explore).not.toHaveBeenCalled()
    choose('1')
    await waitFor(() => expect(screen.queryByText(all.title)).toBeNull())
    await screen.findByText(game.title)
    expect(explore.mock.calls[0][0]).toMatchObject({ categoryId: 1, tags: [] })
    choose('')
    await screen.findByText(all.title)
    expect(fetchBroadcastsMock.mock.calls).toEqual([[], []])
    expect(explore).toHaveBeenCalledTimes(1)
  })

  it('should keep broadcasts and tag filtering usable and retry only categories when category loading fails', async () => {
    categories.mockRejectedValueOnce(new Error('실패'))
    await open()
    enter('롤')
    await waitFor(() => expect(explore).toHaveBeenCalledTimes(1))
    await screen.findByText(game.title)
    click('카테고리 다시 시도')
    await screen.findByRole('option', { name: '게임' })
    expect(categories).toHaveBeenCalledTimes(2)
    expect(explore).toHaveBeenCalledTimes(1)
    expect(fetchBroadcastsMock).toHaveBeenCalledTimes(1)
    expect(screen.getByRole('button', { name: '롤 해제' })).toBeTruthy()
  })

  it('should filter games by 롤 on Enter and 솔랭 on card click without navigation then remove each tag when using the filters and navigate on card body click', async () => {
    await open()
    choose('1')
    enter('롤')
    await screen.findByRole('button', { name: '솔랭 추가' })
    click('솔랭 추가')
    await screen.findByText(game.title)
    expect(screen.queryByText('채널 도착')).toBeNull()
    click('롤 해제')
    click('솔랭 해제')
    await screen.findByText(game.title)
    expect(explore.mock.calls.map(([q]) => [q.categoryId, q.tags])).toEqual([
      [1, []], [1, ['롤']], [1, ['롤', '솔랭']], [1, ['솔랭']], [1, []],
    ])
    fireEvent.click(screen.getByText(game.title))
    await screen.findByText('채널 도착')
  })

  it('should accept 1 selected tags when the trimmed tag length is one', async () => {
    await selectTags(1)
  })

  it('should accept 2 selected tags when the trimmed tag length is two', async () => {
    await selectTags(2)
  })

  it('should accept 3 selected tags when the trimmed tag length is fourteen', async () => {
    await selectTags(3)
  })

  it('should accept 4 selected tags when the trimmed tag length is fifteen', async () => {
    await selectTags(4)
  })

  it('should preserve five selections without duplicates when adding a fifth tag then a case variant', async () => {
    await selectTags(5)
    enter('solo')
    expect(explore).toHaveBeenCalledTimes(5)
    expect(screen.getAllByRole('button', { name: / 해제$/ })).toHaveLength(5)
    expect(screen.queryByRole('alert')).toBeNull()
  })

  it('should explain each rejection and preserve selections when adding blank special jamo sixteen character or sixth distinct tags', async () => {
    await selectTags(5)
    for (const [tag, reason] of [[' ', '입력'], ['!', '한글'], ['ㄱ', '한글'], ['x'.repeat(16), '15'], ['six', '5개']]) {
      enter(tag)
      expect(screen.getByRole('alert').textContent).toContain(reason)
      for (const selected of valid) expect(screen.getByRole('button', { name: selected + ' 해제' })).toBeTruthy()
      expect(explore).toHaveBeenCalledTimes(5)
    }
  })

  it('should show the single matching card then an empty notice when changing from one result to no matches', async () => {
    explore.mockResolvedValueOnce(page([item(21, '전역 21위', 1)])).mockResolvedValueOnce(page([]))
    await open()
    choose('1')
    await screen.findByText('전역 21위')
    expect(screen.getAllByRole('article')).toHaveLength(1)
    choose('2')
    await screen.findByText(empty)
    expect(screen.queryByRole('article')).toBeNull()
  })

  it('should skip the empty notice then append only the last card and hide load more when the first page loses every detail', async () => {
    explore.mockResolvedValueOnce(page([], 'after20')).mockResolvedValueOnce(page([item(21, '마지막', 1)]))
    await open()
    choose('1')
    await screen.findByRole('button', { name: '더 보기' })
    expect(screen.queryByText(empty)).toBeNull()
    click('더 보기')
    await screen.findByText('마지막')
    expect(explore.mock.calls[1][0].cursor).toBe('after20')
    expect(screen.getAllByRole('article')).toHaveLength(1)
    expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull()
  })

  it('should restart with twenty new cards and ignore late pages when category or tags change during load more', async () => {
    for (const change of [() => choose('2'), () => enter('롤')]) {
      let finish!: (value: ReturnType<typeof page>) => void
      const late = new Promise<ReturnType<typeof page>>((resolve) => { finish = resolve })
      const fresh = Array.from({ length: 20 }, (_, i) => item(i + 30, '신규' + i, 30 - i))
      explore.mockClear().mockResolvedValueOnce(page([game], 'old')).mockReturnValueOnce(late)
        .mockResolvedValueOnce(page(fresh))
      await open()
      choose('1')
      await screen.findByRole('button', { name: '더 보기' })
      click('더 보기')
      expect(explore.mock.calls[1][0].cursor).toBe('old')
      change()
      await screen.findByText('신규19')
      expect(explore.mock.calls[2][0].cursor ?? null).toBeNull()
      await act(async () => finish(page([all])))
      expect(screen.getAllByRole('heading', { level: 3 }).map((h) => h.textContent)).toEqual(fresh.map((i) => i.title))
      cleanup()
    }
  })

  it('should retry the same filters when the first request fails', async () => {
    explore.mockRejectedValueOnce(new Error('실패'))
    await open()
    choose('1')
    await screen.findByRole('button', { name: '다시 시도' })
    click('다시 시도')
    await screen.findByText(game.title)
    expect(explore.mock.calls[1][0]).toEqual(explore.mock.calls[0][0])
  })

  it('should preserve cards and retry the same cursor when filtered load more fails', async () => {
    explore.mockResolvedValueOnce(page([game], 'next')).mockRejectedValueOnce(new Error('실패'))
      .mockResolvedValueOnce(page([item(3, '다음 방송', 1)]))
    await open()
    choose('1')
    await screen.findByRole('button', { name: '더 보기' })
    click('더 보기')
    await screen.findByRole('button', { name: '다시 시도' })
    expect(screen.getByText(game.title)).toBeTruthy()
    click('다시 시도')
    await screen.findByText('다음 방송')
    expect(screen.getByText(game.title)).toBeTruthy()
    expect(explore.mock.calls[1][0].cursor).toBe('next')
    expect(explore.mock.calls[2][0]).toEqual(explore.mock.calls[1][0])
  })

  it('should replace accumulated cards when the snapshot changes during pagination', async () => {
    explore.mockResolvedValueOnce(page([game], 'next')).mockResolvedValueOnce(page([item(4, '새 판', 2)], null, 8))
    await open()
    choose('1')
    await screen.findByRole('button', { name: '더 보기' })
    click('더 보기')
    await screen.findByText('새 판')
    expect(screen.queryByText(game.title)).toBeNull()
  })
})
