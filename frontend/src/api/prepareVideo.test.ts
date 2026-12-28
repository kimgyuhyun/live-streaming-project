// @vitest-environment node
import { afterEach, describe, expect, it, vi } from 'vitest'
// @ts-expect-error 데모 실행기는 Node의 ES 모듈이다.
import { prepareVideo } from '../../../demo/prepareVideo.mjs'

afterEach(() => vi.unstubAllGlobals())

describe('prepare', () => {
  it('should leave one generated short video per demo channel when setup runs twice', async () => {
    const items: { title: string; kind: string }[] = []
    const put = vi.fn(async () => new Response(null, { status: 200 }))
    vi.stubGlobal('fetch', put)
    const call = vi.fn(async (method: string, path: string) => {
      if (method === 'GET') return Response.json({ items, hasMore: false })
      if (path === '/studio/videos/uploads') {
        return Response.json({ videoId: 4, uploadUrl: 'https://example.invalid', headers: {
          'Content-Type': 'video/mp4', 'If-None-Match': '*',
        } }, { status: 201 })
      }
      expect(path).toBe('/studio/videos/4/complete')
      items.push({ title: '데모 동영상', kind: 'UPLOAD' })
      return new Response(null, { status: 202 })
    })
    await prepareVideo('session', 1, call)
    await prepareVideo('session', 1, call)
    expect(items).toHaveLength(1)
    expect(put).toHaveBeenCalledTimes(1)
    expect(put).toHaveBeenCalledWith('https://example.invalid', expect.objectContaining({
      method: 'PUT', headers: { 'Content-Type': 'video/mp4', 'If-None-Match': '*' },
      body: expect.any(Uint8Array),
    }))
  })
  it('should report the missing setting and return 503 VIDEO_STORE_UNAVAILABLE on start when storage is not configured', async () => {
    const call = vi.fn(async (method: string) => method === 'GET'
      ? Response.json({ items: [], hasMore: false })
      : Response.json({ code: 'VIDEO_STORE_UNAVAILABLE' }, { status: 503 }))
    await expect(prepareVideo('session', 1, call)).rejects.toThrow('503 VIDEO_STORE_UNAVAILABLE')
  })
})
