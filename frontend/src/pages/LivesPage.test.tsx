import { cleanup, render, screen, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchBroadcasts, type BroadcastItem } from '../api/broadcasts.ts'
import LivesPage from './LivesPage.tsx'

vi.mock('../api/broadcasts.ts', () => ({ fetchBroadcasts: vi.fn() }))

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
