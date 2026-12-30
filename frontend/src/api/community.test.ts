import { afterEach, describe, expect, it, vi } from 'vitest'
import * as community from './community.ts'

afterEach(() => vi.unstubAllGlobals())

describe('community', () => {
  it('should send the approved paths methods bodies versions and registration header when reading and changing posts', async () => {
    const send = vi.fn(async (_url: string, _options: RequestInit) => Response.json({ id: 7 }))
    vi.stubGlobal('fetch', send)
    await community.fetchPosts(2, 'a+b')
    await community.fetchPost(7)
    await community.fetchFollowingPosts()
    await community.createPost('글', 'key')
    await community.editPost(7, { body: '수정', version: 2 })
    await community.deletePost(7)
    await community.likePost(7)
    await community.unlikePost(7)
    expect(send.mock.calls.map(([path, init]) => [path, init.method ?? 'GET', init.body])).toEqual([
      ['/api/channels/2/posts?cursor=a%2Bb', 'GET', undefined],
      ['/api/posts/7', 'GET', undefined],
      ['/api/me/following/posts', 'GET', undefined],
      ['/api/studio/posts', 'POST', '{"body":"글"}'],
      ['/api/studio/posts/7', 'PATCH', '{"body":"수정","version":2}'],
      ['/api/studio/posts/7', 'DELETE', undefined],
      ['/api/posts/7/like', 'PUT', undefined],
      ['/api/posts/7/like', 'DELETE', undefined],
    ])
    expect(new Headers(send.mock.calls[3][1].headers).get('Idempotency-Key')).toBe('key')
  })
})
