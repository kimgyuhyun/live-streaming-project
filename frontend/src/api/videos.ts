import { api } from './client.ts'
import type { Category } from './categories.ts'

export interface VideoItem {
  id: number
  channel: { id: number; name: string; profileImage: string | null }
  title: string
  kind: 'REPLAY' | 'UPLOAD'
  durationSeconds: number | null
  views: number
  publishedAt: string | null
  tags: string[]
  imageName: string | null
  partial: boolean
  liveViewers: number | null
}

export interface VideoDetail {
  video: VideoItem
  category: Category | null
  playbackUrl: string
  expiresAt: string
}

export interface VideoPage {
  items: VideoItem[]
  hasMore: boolean
}

export function fetchVideo(id: number): Promise<VideoDetail> {
  return api<VideoDetail>(`/videos/${id}`)
}

export function fetchChannelVideos(channelId: number, offset: number): Promise<VideoPage> {
  return api<VideoPage>(`/channels/${channelId}/videos?offset=${offset}`)
}
