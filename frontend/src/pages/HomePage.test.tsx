import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchBroadcasts, type BroadcastItem, type BroadcastListResponse } from '../api/broadcasts.ts'
import HomePage from './HomePage.tsx'

vi.mock('../api/broadcasts.ts', () => ({ fetchBroadcasts: vi.fn() }))

const fetchBroadcastsMock = vi.mocked(fetchBroadcasts)

function item(broadcastId: number, title = `제목${broadcastId}`, viewerCount: number | undefined = 10): BroadcastItem {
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

function page(snapshot: number | null, items: BroadcastItem[], hasMore = false): BroadcastListResponse {
  return { snapshot, items, hasMore }
}

function renderPage() {
  render(
    <MemoryRouter initialEntries={['/']}>
      <Routes>
        <Route path="/" element={<HomePage />} />
        <Route path="/channels/:channelId" element={<p>채널 화면</p>} />
      </Routes>
    </MemoryRouter>,
  )
}

function liveSection(): HTMLElement {
  return screen.getByRole('region', { name: '인기 LIVE' })
}

function cardTitles(): string[] {
  return within(liveSection())
    .getAllByRole('article')
    .map((card) => within(card).getByRole('heading').textContent ?? '')
}

beforeEach(() => {
  fetchBroadcastsMock.mockReset()
  fetchBroadcastsMock.mockResolvedValue(page(null, []))
})

afterEach(cleanup)

describe('HomePage', () => {
  it('should render the thumbnail URL for channel 21 on its popular live card', async () => {
    fetchBroadcastsMock.mockResolvedValue(page(7, [{ ...item(1, '채널 21 방송'), channelId: 21 }]))
    renderPage()

    const card = (await screen.findByText('채널 21 방송')).closest('article') as HTMLElement

    expect(card.querySelector('img')?.getAttribute('src')).toBe('/thumbnails/live/21.jpg')
  })

  it('should show the default thumbnail on the popular live card after its image fails to load', async () => {
    fetchBroadcastsMock.mockResolvedValue(page(7, [{ ...item(1, '채널 21 방송'), channelId: 21 }]))
    renderPage()

    const card = (await screen.findByText('채널 21 방송')).closest('article') as HTMLElement
    const thumbnail = card.querySelector('img')
    expect(thumbnail).not.toBeNull()
    fireEvent.error(thumbnail!)

    expect(within(card).getByRole('img', { name: '기본 썸네일' })).not.toBeNull()
    expect(thumbnail!.isConnected && !thumbnail!.hidden).toBe(false)
  })

  it('should show ordered tags only on tagged popular live cards', async () => {
    const tagged = { ...item(1, '태그 방송'), tags: ['롤', '랭크'] }
    const untagged = { ...item(2, '일반 방송'), tags: [] }
    fetchBroadcastsMock.mockResolvedValue(page(7, [tagged, untagged]))
    renderPage()

    const taggedCard = (await screen.findByText('태그 방송')).closest('article') as HTMLElement
    const untaggedCard = screen.getByText('일반 방송').closest('article') as HTMLElement

    expect(within(taggedCard).getAllByRole('listitem').map((item) => item.textContent)).toEqual(['롤', '랭크'])
    expect(within(untaggedCard).queryByRole('list')).toBeNull()
  })

  it('should show the chosen category on its popular live card and omit it from an uncategorized card', async () => {
    const categorized = { ...item(1, '분류 방송'), category: { id: 1, name: '리그 오브 레전드' } }
    const uncategorized = { ...item(2, '미분류 방송'), category: null }
    fetchBroadcastsMock.mockResolvedValue(page(7, [categorized, uncategorized]))
    renderPage()

    const withCategory = (await screen.findByText('분류 방송')).closest('article') as HTMLElement
    const withoutCategory = screen.getByText('미분류 방송').closest('article') as HTMLElement
    expect(within(withCategory).getByText('리그 오브 레전드')).not.toBeNull()
    expect(within(withoutCategory).queryByText('리그 오브 레전드')).toBeNull()
  })

  it('should request the first batch without snapshot or offset when the page opens', async () => {
    renderPage()
    await screen.findByText('지금 방송 중인 채널이 없습니다')

    expect(fetchBroadcastsMock.mock.calls).toEqual([[]])
  })

  it('should list the cards in the order the server returns', async () => {
    fetchBroadcastsMock.mockResolvedValue(page(7, [item(3, '가'), item(1, '나'), item(2, '다')]))
    renderPage()
    await screen.findByText('가')

    expect(cardTitles()).toEqual(['가', '나', '다'])
  })

  it('should show the default thumbnail, title, channel name and viewer count on each card', async () => {
    fetchBroadcastsMock.mockResolvedValue(page(7, [item(1, '저지연 실험', 9)]))
    renderPage()
    const card = (await screen.findByText('저지연 실험')).closest('article') as HTMLElement

    expect([
      within(card).queryByRole('img', { name: '기본 썸네일' }) !== null,
      within(card).queryByText('저지연 실험') !== null,
      within(card).queryByText('채널1') !== null,
      within(card).queryByText('9명') !== null,
    ]).toEqual([true, true, true, true])
  })

  it('should go to the channel page when a card is clicked', async () => {
    fetchBroadcastsMock.mockResolvedValue(page(7, [item(1, '저지연 실험')]))
    renderPage()

    fireEvent.click(await screen.findByText('저지연 실험'))

    expect(screen.getByText('채널 화면')).not.toBeNull()
  })

  it("should go to the card's channel page, not the broadcast id, when a card is clicked", async () => {
    fetchBroadcastsMock.mockResolvedValue(page(7, [item(1, '저지연 실험')]))
    renderPage()

    const link = (await screen.findByText('저지연 실험')).closest('a') as HTMLAnchorElement

    expect(link.getAttribute('href')).toBe('/channels/101')
  })

  it('should append the next batch below when 더 보기 is clicked', async () => {
    fetchBroadcastsMock
      .mockResolvedValueOnce(page(7, [item(1, '가'), item(2, '나')], true))
      .mockResolvedValueOnce(page(7, [item(3, '다')]))
    renderPage()
    await screen.findByText('가')

    fireEvent.click(screen.getByRole('button', { name: '더 보기' }))
    await screen.findByText('다')

    expect(cardTitles()).toEqual(['가', '나', '다'])
  })

  it('should hide 더 보기 when hasMore is false', async () => {
    fetchBroadcastsMock.mockResolvedValue(page(7, [item(1, '가')], false))
    renderPage()
    await screen.findByText('가')

    expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull()
  })

  it('should show cards without a viewer count when the list comes without viewerCount', async () => {
    fetchBroadcastsMock.mockResolvedValue(page(null, [{ ...item(1, '가'), viewerCount: undefined }]))
    renderPage()
    const card = (await screen.findByText('가')).closest('article') as HTMLElement

    expect(within(card).queryByText(/명$/)).toBeNull()
  })

  it('should show 지금 방송 중인 채널이 없습니다 when nothing is live', async () => {
    renderPage()

    expect(await screen.findByText('지금 방송 중인 채널이 없습니다')).not.toBeNull()
  })

  it('should redraw the list from the new batch when 더 보기 returns a different snapshot', async () => {
    fetchBroadcastsMock
      .mockResolvedValueOnce(page(7, [item(1, '가'), item(2, '나')], true))
      .mockResolvedValueOnce(page(9, [item(5, '마'), item(6, '바')], true))
    renderPage()
    await screen.findByText('가')

    fireEvent.click(screen.getByRole('button', { name: '더 보기' }))
    await screen.findByText('마')

    expect(cardTitles()).toEqual(['마', '바'])
  })

  it('should link 인기 LIVE 전체보기 to the 전체 방송 page', () => {
    renderPage()

    const section = screen.getByRole('region', { name: '인기 LIVE' })
    expect(within(section).getByRole('link', { name: '전체보기' }).getAttribute('href')).toBe('/lives')
  })

  it('should link 이런 카테고리는 어때요? 전체보기 to the categories page', () => {
    renderPage()

    const section = screen.getByRole('region', { name: '이런 카테고리는 어때요?' })
    expect(within(section).getByRole('link', { name: '전체보기' }).getAttribute('href')).toBe('/categories')
  })

  it('should show each category with its live count', () => {
    renderPage()

    const section = screen.getByRole('region', { name: '이런 카테고리는 어때요?' })
    expect(within(section).getByText('라이브 240개')).not.toBeNull()
  })
})
