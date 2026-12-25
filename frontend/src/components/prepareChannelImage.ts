import type { ChannelImageKind } from '../api/channels.ts'

// 고른 파일을 올릴 수 없다. message는 화면에 그대로 보이는 이유다
export class ImageRejectedError extends Error {}

export interface CropArea {
  x: number
  y: number
  width: number
  height: number
}

export function cropArea(width: number, height: number, kind: ChannelImageKind): CropArea {
  throw new Error('not implemented')
}

export async function prepareChannelImage(file: File, kind: ChannelImageKind): Promise<Blob> {
  throw new Error('not implemented')
}
