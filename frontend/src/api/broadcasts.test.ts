import { afterEach, describe, expect, it, vi } from 'vitest'
import { fetchLiveCategories } from './broadcasts.ts'

afterEach(() => vi.unstubAllGlobals())

describe('fetchLiveCategories', () => {
  it('should request /api/broadcasts/categories with the given abort signal when called', async () => {
    const fetchMock = vi.fn(async (_url: string, _init: RequestInit) => Response.json([]))
    vi.stubGlobal('fetch', fetchMock)
    const { signal } = new AbortController()

    await fetchLiveCategories(signal)

    expect(fetchMock.mock.calls.map(([url, init]) => [url, init.signal === signal])).toEqual([
      ['/api/broadcasts/categories', true],
    ])
  })
})
