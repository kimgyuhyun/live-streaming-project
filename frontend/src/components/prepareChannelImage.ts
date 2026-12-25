import type { ChannelImageKind } from '../api/channels.ts'

// 고른 파일을 올릴 수 없다. message는 화면에 그대로 보이는 이유다
export class ImageRejectedError extends Error {}

export interface CropArea {
  x: number
  y: number
  width: number
  height: number
}

// 저장하는 크기와 가장 작은 크기. 서버(ChannelImageKind)와 같다
const SIZES = {
  profile: { width: 320, height: 320, minWidth: 80, minHeight: 80 },
  banner: { width: 1200, height: 300, minWidth: 300, minHeight: 75 },
}

export const IMAGE_FILE_TYPES = ['image/jpeg', 'image/png', 'image/webp']
export const IMAGE_TOO_LARGE_MESSAGE = '이미지가 너무 큽니다'

const MAX_FILE_BYTES = 5_242_880
const MAX_PIXELS = 25_000_000
const MAX_UPLOAD_BYTES = 1_048_576
const QUALITIES = [0.9, 0.8, 0.7]

// 가운데에서 비율에 맞는 가장 큰 칸
export function cropArea(width: number, height: number, kind: ChannelImageKind): CropArea {
  if (kind === 'preview') throw new Error('not implemented')
  const size = SIZES[kind]
  const ratio = size.width / size.height
  const cropWidth = Math.min(width, height * ratio)
  const cropHeight = cropWidth / ratio
  return { x: (width - cropWidth) / 2, y: (height - cropHeight) / 2, width: cropWidth, height: cropHeight }
}

// 고른 파일을 가운데로 잘라 올릴 크기의 JPEG로 만든다(PRD channel C7). 작은 이미지는 키우지 않는다
export async function prepareChannelImage(file: File, kind: ChannelImageKind): Promise<Blob> {
  if (kind === 'preview') throw new Error('not implemented')
  if (!IMAGE_FILE_TYPES.includes(file.type)) {
    throw new ImageRejectedError('JPG, PNG, WebP 파일만 올릴 수 있습니다')
  }
  if (file.size > MAX_FILE_BYTES) {
    throw new ImageRejectedError('5MB 이하의 파일을 골라 주세요')
  }

  const url = URL.createObjectURL(file)
  try {
    return await drawJpeg(await loadImage(url), kind)
  } finally {
    URL.revokeObjectURL(url)
  }
}

function unreadable() {
  return new ImageRejectedError('이미지를 읽을 수 없습니다. 다른 파일을 골라 주세요')
}

function loadImage(url: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const image = new Image()
    image.onload = () => resolve(image)
    image.onerror = () => reject(unreadable())
    image.src = url
  })
}

async function drawJpeg(image: HTMLImageElement, kind: ChannelImageKind): Promise<Blob> {
  const { naturalWidth, naturalHeight } = image
  if (naturalWidth * naturalHeight > MAX_PIXELS) {
    throw new ImageRejectedError('이미지가 너무 큽니다. 더 작은 이미지를 골라 주세요')
  }
  if (kind === 'preview') throw new Error('not implemented')
  const size = SIZES[kind]
  const area = cropArea(naturalWidth, naturalHeight, kind)
  if (area.width < size.minWidth || area.height < size.minHeight) {
    throw new ImageRejectedError(
      `이미지가 너무 작습니다. ${size.minWidth}×${size.minHeight} 이상의 이미지를 골라 주세요`,
    )
  }

  const canvas = document.createElement('canvas')
  canvas.width = Math.min(size.width, Math.floor(area.width))
  canvas.height = Math.round((canvas.width * size.height) / size.width)
  const context = canvas.getContext('2d')
  if (context === null) throw unreadable()
  // JPEG에는 투명이 없다. 바탕을 칠하지 않으면 투명한 곳이 검게 나온다
  context.fillStyle = '#fff'
  context.fillRect(0, 0, canvas.width, canvas.height)
  context.imageSmoothingQuality = 'high'
  context.drawImage(image, area.x, area.y, area.width, area.height, 0, 0, canvas.width, canvas.height)

  for (const quality of QUALITIES) {
    const jpeg = await toJpeg(canvas, quality)
    if (jpeg.size <= MAX_UPLOAD_BYTES) return jpeg
  }
  throw new ImageRejectedError(IMAGE_TOO_LARGE_MESSAGE)
}

function toJpeg(canvas: HTMLCanvasElement, quality: number): Promise<Blob> {
  return new Promise((resolve, reject) => {
    canvas.toBlob((blob) => (blob ? resolve(blob) : reject(unreadable())), 'image/jpeg', quality)
  })
}
