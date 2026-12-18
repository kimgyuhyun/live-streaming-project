import { afterEach, describe, expect, it, vi } from 'vitest'
import { fetchBroadcastExplore } from './broadcasts.ts'

afterEach(() => vi.unstubAllGlobals())

describe('fetchBroadcastExplore', () => {
  it('should send repeated tag values and the selected category sort and cursor when requesting more', async () => {
    const fetchMock = vi.fn(async (_url: string) => Response.json({ items: [], hasMore: false }))
    vi.stubGlobal('fetch', fetchMock)
    await fetchBroadcastExplore({ categoryId: 1, tags: ['롤', '솔랭'], sort: 'VIEWERS_DESC', cursor: 'a+b' })
    const url = new URL(fetchMock.mock.calls[0][0], 'http://localhost')
    expect(url.pathname).toBe('/api/broadcasts/explore')
    expect(url.searchParams.getAll('tag')).toEqual(['롤', '솔랭'])
    expect(url.searchParams.get('categoryId')).toBe('1')
    expect(url.searchParams.get('sort')).toBe('VIEWERS_DESC')
    expect(url.searchParams.get('cursor')).toBe('a+b')
  })

  it('should send ascending or latest sort with filters and cursor when requesting another page', async () => {
    const fetchMock = vi.fn(async (_url: string) => Response.json({ items: [], hasMore: false }))
    vi.stubGlobal('fetch', fetchMock)
    for (const sort of ['VIEWERS_ASC', 'LATEST'] as const) {
      await fetchBroadcastExplore({ categoryId: 1, tags: ['롤', '솔랭'], sort, cursor: 'a+b' })
      const url = new URL(fetchMock.mock.calls.at(-1)![0], 'http://localhost')
      expect(url.pathname).toBe('/api/broadcasts/explore')
      expect(url.searchParams.get('categoryId')).toBe('1')
      expect(url.searchParams.getAll('tag')).toEqual(['롤', '솔랭'])
      expect(url.searchParams.get('sort')).toBe(sort)
      expect(url.searchParams.get('cursor')).toBe('a+b')
    }
  })
})
