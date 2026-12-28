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
  resumeSeconds: number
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

export type VideoSort = 'latest' | 'popular'

export interface VideoFilter {
  categoryId?: number
  sort: VideoSort
  offset: number
}

export function fetchVideos({ categoryId, sort, offset }: VideoFilter): Promise<VideoPage> {
  const params = new URLSearchParams({ sort, offset: String(offset) })
  if (categoryId !== undefined) params.set('categoryId', String(categoryId))
  return api<VideoPage>(`/videos?${params}`)
}

export function fetchChannelVideos(channelId: number, offset: number, sort: VideoSort): Promise<VideoPage> {
  return api<VideoPage>(`/channels/${channelId}/videos?sort=${sort}&offset=${offset}`)
}

export function fetchFollowingVideos(offset: number): Promise<VideoPage> {
  return api<VideoPage>(`/me/following/videos?offset=${offset}`)
}

export interface HistoryItem extends VideoItem {
  watchedAt: string
  positionSeconds: number
}

export interface HistoryPage {
  items: HistoryItem[]
  hasMore: boolean
}

function historyHeaders(memberId: number) {
  return { 'X-Member-Id': String(memberId) }
}

export function fetchHistory(offset: number, memberId: number): Promise<HistoryPage> {
  return api<HistoryPage>(`/me/watch-history?offset=${offset}`, { headers: historyHeaders(memberId) })
}

export function savePosition(id: number, seconds: number, memberId: number): Promise<void> {
  return api<void>(`/me/watch-history/${id}`, {
    headers: historyHeaders(memberId),
    method: 'PUT', body: JSON.stringify({ positionSeconds: seconds }), keepalive: true,
  })
}

export function removeHistory(id: number, memberId: number): Promise<void> {
  return api<void>(`/me/watch-history/${id}`, { method: 'DELETE', headers: historyHeaders(memberId) })
}

export function clearHistory(memberId: number): Promise<void> {
  return api<void>('/me/watch-history', { method: 'DELETE', headers: historyHeaders(memberId) })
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
