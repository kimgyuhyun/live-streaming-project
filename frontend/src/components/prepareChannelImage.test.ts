import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cropArea, ImageRejectedError, prepareChannelImage } from './prepareChannelImage.ts'

// jsdom은 그림을 풀지 못하고 캔버스도 없다. 풀린 크기와 캔버스가 만드는 파일 크기를 정해 두고, 무엇을 어떻게 그렸는지 본다
let source: { width: number; height: number } | null
let bytesByQuality: (quality: number) => number
const opened = vi.fn()
const context = { fillStyle: '', imageSmoothingQuality: '', fillRect: vi.fn(), drawImage: vi.fn() }
const encoded = vi.fn()

class FakeImage {
  onload: (() => void) | null = null
  onerror: (() => void) | null = null
  naturalWidth = 0
  naturalHeight = 0
  set src(url: string) {
    opened(url)
    queueMicrotask(() => {
      if (source === null) {
        this.onerror?.()
        return
      }
      this.naturalWidth = source.width
      this.naturalHeight = source.height
      this.onload?.()
    })
  }
}

function file(type: string, size = 10, name = 'a.jpg') {
  const picked = new File(['x'], name, { type })
  Object.defineProperty(picked, 'size', { value: size })
  return picked
}

async function rejection(promise: Promise<Blob>): Promise<string> {
  const error = await promise.then(
    () => null,
    (e: unknown) => e,
  )
  expect(error).toBeInstanceOf(ImageRejectedError)
  return (error as Error).message
}

beforeEach(() => {
  source = { width: 1600, height: 900 }
  bytesByQuality = () => 1000
  for (const mock of [opened, context.fillRect, context.drawImage, encoded]) mock.mockReset()
  context.fillStyle = ''
  vi.stubGlobal('Image', FakeImage)
  URL.createObjectURL = vi.fn(() => 'blob:source')
  URL.revokeObjectURL = vi.fn()
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(context as never)
  vi.spyOn(HTMLCanvasElement.prototype, 'toBlob').mockImplementation(function (this: HTMLCanvasElement, done, type, quality) {
    encoded(this.width, this.height, type, quality)
    done(new Blob([new Uint8Array(bytesByQuality(quality as number))], { type }))
  })
})

afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

describe('cropArea', () => {
  it('should take the center of the image in the ratio of the kind', () => {
    expect(cropArea(1600, 900, 'profile')).toEqual({ x: 350, y: 0, width: 900, height: 900 })
    expect(cropArea(900, 1600, 'profile')).toEqual({ x: 0, y: 350, width: 900, height: 900 })
    expect(cropArea(1000, 2000, 'banner')).toEqual({ x: 0, y: 875, width: 1000, height: 250 })
    expect(cropArea(5000, 1000, 'banner')).toEqual({ x: 500, y: 0, width: 4000, height: 1000 })
  })

  it('should take the center in 16:9 when the kind is preview', () => {
    expect(cropArea(1920, 1080, 'preview')).toEqual({ x: 0, y: 0, width: 1920, height: 1080 })
    expect(cropArea(3200, 900, 'preview')).toEqual({ x: 800, y: 0, width: 1600, height: 900 })
    expect(cropArea(1600, 2000, 'preview')).toEqual({ x: 0, y: 550, width: 1600, height: 900 })
  })
})

describe('prepareChannelImage', () => {
  it('should make a 1280x720 JPEG from a 1920x1080 file when the kind is preview', async () => {
    source = { width: 1920, height: 1080 }

    const image = await prepareChannelImage(file('image/jpeg'), 'preview')

    expect(context.drawImage).toHaveBeenCalledWith(expect.any(FakeImage), 0, 0, 1920, 1080, 0, 0, 1280, 720)
    expect(encoded.mock.calls).toEqual([[1280, 720, 'image/jpeg', 0.9]])
    expect(image.type).toBe('image/jpeg')
  })

  it('should accept a 320x180 file but reject 319x180 with the minimum size in the message when the kind is preview', async () => {
    source = { width: 320, height: 180 }
    await prepareChannelImage(file('image/jpeg'), 'preview')
    expect(encoded.mock.calls).toEqual([[320, 180, 'image/jpeg', 0.9]])

    source = { width: 319, height: 180 }
    expect(await rejection(prepareChannelImage(file('image/jpeg'), 'preview'))).toBe(
      '이미지가 너무 작습니다. 320×180 이상의 이미지를 골라 주세요',
    )
  })

  it('should draw the center of a 1600x900 file on white at 320x320 with quality 0.9', async () => {
    let backgroundWhenFilled = ''
    context.fillRect.mockImplementation(() => {
      backgroundWhenFilled = context.fillStyle
      expect(context.drawImage).not.toHaveBeenCalled()
    })

    const image = await prepareChannelImage(file('image/jpeg'), 'profile')

    expect(context.fillRect).toHaveBeenCalledWith(0, 0, 320, 320)
    expect(backgroundWhenFilled).toBe('#fff')
    expect(context.drawImage).toHaveBeenCalledWith(expect.any(FakeImage), 350, 0, 900, 900, 0, 0, 320, 320)
    expect(encoded.mock.calls).toEqual([[320, 320, 'image/jpeg', 0.9]])
    expect(image.type).toBe('image/jpeg')
  })

  it('should not enlarge the image when the cropped area is smaller than the target', async () => {
    source = { width: 1000, height: 400 }

    await prepareChannelImage(file('image/png'), 'banner')

    expect(context.drawImage).toHaveBeenCalledWith(expect.any(FakeImage), 0, 75, 1000, 250, 0, 0, 1000, 250)
    expect(encoded.mock.calls).toEqual([[1000, 250, 'image/jpeg', 0.9]])
  })

  it('should accept a crop of 80x80 or 300x75 but reject 79x79 or 299x75 with the minimum size in the message', async () => {
    source = { width: 80, height: 200 }
    await prepareChannelImage(file('image/jpeg'), 'profile')
    source = { width: 300, height: 75 }
    await prepareChannelImage(file('image/jpeg'), 'banner')
    expect(encoded.mock.calls.map(([width, height]) => [width, height])).toEqual([
      [80, 80],
      [300, 75],
    ])

    source = { width: 79, height: 200 }
    expect(await rejection(prepareChannelImage(file('image/jpeg'), 'profile'))).toBe(
      '이미지가 너무 작습니다. 80×80 이상의 이미지를 골라 주세요',
    )
    source = { width: 299, height: 75 }
    expect(await rejection(prepareChannelImage(file('image/jpeg'), 'banner'))).toBe(
      '이미지가 너무 작습니다. 300×75 이상의 이미지를 골라 주세요',
    )
  })

  it('should accept a file of 5242880 bytes but reject 5242881 bytes', async () => {
    await prepareChannelImage(file('image/webp', 5_242_880), 'profile')
    expect(encoded).toHaveBeenCalledTimes(1)

    expect(await rejection(prepareChannelImage(file('image/webp', 5_242_881), 'profile'))).toBe(
      '5MB 이하의 파일을 골라 주세요',
    )
  })

  it('should accept 25000000 pixels but reject more', async () => {
    source = { width: 5000, height: 5000 }
    await prepareChannelImage(file('image/jpeg'), 'profile')
    expect(encoded).toHaveBeenCalledTimes(1)

    source = { width: 5000, height: 5001 }
    expect(await rejection(prepareChannelImage(file('image/jpeg'), 'profile'))).toBe(
      '이미지가 너무 큽니다. 더 작은 이미지를 골라 주세요',
    )
    expect(encoded).toHaveBeenCalledTimes(1)
  })

  it('should lower the quality to 0.8 and 0.7 while the result is over 1048576 bytes and reject when it still is', async () => {
    bytesByQuality = (quality) => (quality === 0.7 ? 1_048_576 : 1_048_577)

    const image = await prepareChannelImage(file('image/jpeg'), 'banner')

    expect(encoded.mock.calls.map((call) => call[3])).toEqual([0.9, 0.8, 0.7])
    expect(image.size).toBe(1_048_576)

    bytesByQuality = () => 1_048_577
    expect(await rejection(prepareChannelImage(file('image/jpeg'), 'banner'))).toBe('이미지가 너무 큽니다')
  })

  it('should reject a GIF without reading it', async () => {
    expect(await rejection(prepareChannelImage(file('image/gif', 10, 'a.gif'), 'profile'))).toBe(
      'JPG, PNG, WebP 파일만 올릴 수 있습니다',
    )
    expect(opened).not.toHaveBeenCalled()
  })

  it('should reject a text file renamed to jpg as unreadable', async () => {
    source = null

    expect(await rejection(prepareChannelImage(file('image/jpeg'), 'profile'))).toBe(
      '이미지를 읽을 수 없습니다. 다른 파일을 골라 주세요',
    )
  })
})
