import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  fetchBroadcasts,
  fetchLiveCategories,
  type BroadcastItem,
  type BroadcastListResponse,
  type LiveCategory,
} from '../api/broadcasts.ts'
import HomePage from './HomePage.tsx'

vi.mock('../api/broadcasts.ts', () => ({ fetchBroadcasts: vi.fn(), fetchLiveCategories: vi.fn() }))

const fetchBroadcastsMock = vi.mocked(fetchBroadcasts)
const fetchLiveCategoriesMock = vi.mocked(fetchLiveCategories)

// 서버가 준 순서를 그대로 쓰는지 보려고 시청자 수 순으로 두지 않는다
const TWELVE: LiveCategory[] = [
  { categoryId: 43, name: '저스트 채팅', viewerCount: 28310, liveCount: 171 },
  { categoryId: 44, name: '음악', viewerCount: 7, liveCount: 2 },
  { categoryId: 50, name: '공부', viewerCount: 9088, liveCount: 1240 },
  { categoryId: 46, name: '그림', viewerCount: 0, liveCount: 1 },
  { categoryId: 48, name: '운동', viewerCount: 5, liveCount: 1 },
  { categoryId: 1, name: '리그 오브 레전드', viewerCount: 6, liveCount: 1 },
  { categoryId: 45, name: '먹방', viewerCount: 4, liveCount: 1 },
  { categoryId: 47, name: 'ASMR', viewerCount: 3, liveCount: 1 },
  { categoryId: 49, name: '여행', viewerCount: 2, liveCount: 1 },
  { categoryId: 52, name: '기타', viewerCount: 1, liveCount: 1 },
  { categoryId: 27, name: 'VRChat', viewerCount: 1, liveCount: 1 },
  { categoryId: 29, name: '마인크래프트', viewerCount: 1, liveCount: 1 },
]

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
    profileImage: null,
    previewImage: null,
  }
}

function page(snapshot: number | null, items: BroadcastItem[], hasMore = false): BroadcastListResponse {
  return { snapshot, items, hasMore }
}

// 지금 주소를 글자로 보인다
function Address() {
  const { pathname, search } = useLocation()
  return <p>{pathname + search}</p>
}

function renderPage() {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={['/']}>
        <Routes>
          <Route path="/" element={<HomePage />} />
          <Route path="/channels/:channelId" element={<p>채널 화면</p>} />
          <Route path="/lives" element={<Address />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

function liveSection(): HTMLElement {
  return screen.getByRole('region', { name: '인기 LIVE' })
}

function categorySection(): HTMLElement {
  return screen.getByRole('region', { name: '이런 카테고리는 어때요?' })
}

function cardTitles(): string[] {
  return within(liveSection())
    .getAllByRole('article')
    .map((card) => within(card).getByRole('heading').textContent ?? '')
}

beforeEach(() => {
  fetchBroadcastsMock.mockReset()
  fetchBroadcastsMock.mockResolvedValue(page(null, []))
  fetchLiveCategoriesMock.mockReset()
  fetchLiveCategoriesMock.mockResolvedValue([])
})

afterEach(cleanup)

describe('HomePage', () => {
  it('should pass the profile image to the live card', async () => {
    fetchBroadcastsMock.mockResolvedValue(page(7, [{ ...item(1, '가'), profileImage: 'owner' }]))
    renderPage()

    const card = (await within(liveSection()).findByText('가')).closest('li') as HTMLElement
    expect(card.querySelector('img[src="/images/owner.jpg"]')).not.toBeNull()
  })

  it('should pass the preview image to the popular live card', async () => {
    fetchBroadcastsMock.mockResolvedValue(page(7, [{ ...item(1, '가'), profileImage: 'owner', previewImage: 'stage' }]))
    renderPage()

    const card = (await within(liveSection()).findByText('가')).closest('li') as HTMLElement
    expect(card.querySelector('img[src="/images/stage.jpg"]')).not.toBeNull()
  })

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
    fetchLiveCategoriesMock.mockResolvedValue(TWELVE)
    renderPage()

    const section = screen.getByRole('region', { name: '이런 카테고리는 어때요?' })
    return within(section)
      .findByText('저스트 채팅')
      .then((name) => {
        const card = name.closest('article') as HTMLElement
        expect(within(card).getByText('라이브 171개')).not.toBeNull()
      })
  })

  it('should show the first 10 categories in server order with name, viewer count and live count when 12 are live', async () => {
    fetchLiveCategoriesMock.mockResolvedValue(TWELVE)
    renderPage()
    await within(categorySection()).findByText('음악')

    const cards = within(categorySection()).getAllByRole('article')
    expect(cards.map((card) => card.textContent)).toEqual([
      '2.8만명저스트 채팅라이브 171개',
      '7명음악라이브 2개',
      '9,088명공부라이브 1,240개',
      '0명그림라이브 1개',
      '5명운동라이브 1개',
      '6명리그 오브 레전드라이브 1개',
      '4명먹방라이브 1개',
      '3명ASMR라이브 1개',
      '2명여행라이브 1개',
      '1명기타라이브 1개',
    ])
  })

  it('should open the lives filtered by that category when a category card is clicked', async () => {
    fetchLiveCategoriesMock.mockResolvedValue(TWELVE)
    renderPage()

    fireEvent.click(await within(categorySection()).findByText('음악'))

    expect(screen.getByText('/lives?categoryId=44')).not.toBeNull()
  })

  it('should leave out only the viewer count of a category card when the response has no viewerCount', async () => {
    fetchLiveCategoriesMock.mockResolvedValue([{ categoryId: 44, name: '음악', liveCount: 2 }])
    renderPage()
    await within(categorySection()).findByText('라이브 2개')

    expect(
      within(categorySection())
        .getAllByRole('article')
        .map((card) => card.textContent),
    ).toEqual(['음악라이브 2개'])
  })

  it('should show only the section title when the first category response has not arrived', async () => {
    fetchLiveCategoriesMock.mockReturnValue(new Promise(() => {}))
    renderPage()
    await screen.findByText('지금 방송 중인 채널이 없습니다')

    expect(fetchLiveCategoriesMock).toHaveBeenCalledTimes(1)
    expect(categorySection().textContent).toBe('이런 카테고리는 어때요?전체보기')
  })
})
