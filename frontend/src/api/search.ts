import { api } from './client.ts'
import type { BroadcastItem } from './broadcasts.ts'

export type ChannelSearchItem = {
  channelId: number
  name: string
  followerCount: number
  live: boolean
  // 채널의 프로필 이미지 이름. 올린 것이 없으면 null(#177)
  profileImage: string | null
}

export type ChannelSearchPage = {
  items: ChannelSearchItem[]
  hasMore: boolean
}

export type BroadcastSearchPage = {
  snapshot: number | null
  items: BroadcastItem[]
  hasMore: boolean
  nextCursor: string | null
}

export function fetchBroadcastSearch(q: string, cursor: string | null, signal?: AbortSignal): Promise<BroadcastSearchPage> {
  const params = new URLSearchParams({ q })
  if (cursor !== null) params.set('cursor', cursor)
  return api<BroadcastSearchPage>(`/search/broadcasts?${params}`, { signal })
}

export const SEARCH_QUERY_GUIDANCE = '검색어를 1~30자로 입력해 주세요.'

export function isValidSearchQuery(query: string) {
  return query.length >= 1 && query.length <= 30
}

export function fetchChannelSearch(q: string, offset: number, signal?: AbortSignal): Promise<ChannelSearchPage> {
  const params = new URLSearchParams({ q, offset: String(offset) })
  return api<ChannelSearchPage>(`/search/channels?${params}`, { signal })
}
