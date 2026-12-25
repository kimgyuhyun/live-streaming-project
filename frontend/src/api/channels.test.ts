import { afterEach, describe, expect, it, vi } from 'vitest'
import { uploadChannelImage } from './channels.ts'

afterEach(() => vi.unstubAllGlobals())

describe('uploadChannelImage', () => {
  it('should send the image as image/jpeg with PUT', async () => {
    const fetchMock = vi.fn(async (_url: string, _init: RequestInit) => Response.json({ id: 7 }))
    vi.stubGlobal('fetch', fetchMock)
    const image = new Blob(['jpeg'], { type: 'image/jpeg' })

    const channel = await uploadChannelImage('banner', image)

    const [url, init] = fetchMock.mock.calls[0]
    expect(url).toBe('/api/studio/images/banner')
    expect(init.method).toBe('PUT')
    expect(new Headers(init.headers).get('Content-Type')).toBe('image/jpeg')
    expect(init.body).toBe(image)
    expect(channel.id).toBe(7)
  })
})
