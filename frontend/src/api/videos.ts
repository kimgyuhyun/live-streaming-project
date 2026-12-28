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

export function recordView(id: number, browserId: string): Promise<void> {
  return api<void>(`/videos/${id}/views`, { method: 'POST', body: JSON.stringify({ browserId }) })
}

export function fetchVideo(id: number): Promise<VideoDetail> {
  return api<VideoDetail>(`/videos/${id}`)
}

export function fetchChannelVideos(channelId: number, offset: number): Promise<VideoPage> {
  return api<VideoPage>(`/channels/${channelId}/videos?offset=${offset}`)
}

export interface StudioVideo extends VideoItem {
  status: 'PROCESSING' | 'READY' | 'FAILED'
  isPublic: boolean
  failureReason: string | null
  retryable: boolean
  retryUntil?: string | null
  createdAt: string
  category: Category | null
}

export interface StudioVideoPage {
  items: StudioVideo[]
  hasMore: boolean
}

export interface VideoPatch {
  title?: string
  categoryId?: number | null
  tags?: string[]
  isPublic?: boolean
}

export function fetchStudioVideos(offset: number): Promise<StudioVideoPage> {
  return api<StudioVideoPage>(`/studio/videos?offset=${offset}`)
}

export function editVideo(id: number, patch: VideoPatch): Promise<void> {
  return api<void>(`/studio/videos/${id}`, { method: 'PATCH', body: JSON.stringify(patch) })
}

export function deleteVideo(id: number): Promise<void> {
  return api<void>(`/studio/videos/${id}`, { method: 'DELETE' })
}

export function retryVideo(id: number): Promise<void> {
  return api<void>(`/studio/videos/${id}/retry`, { method: 'POST' })
}
