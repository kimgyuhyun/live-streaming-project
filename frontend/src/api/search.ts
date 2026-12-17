import { api } from './client.ts'
import type { BroadcastItem } from './broadcasts.ts'

export type ChannelSearchItem = {
  channelId: number
  name: string
  followerCount: number
  live: boolean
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

export function fetchBroadcastSearch(_q: string, _cursor: string | null, _signal?: AbortSignal): Promise<BroadcastSearchPage> {
  throw new Error('not implemented')
}

export const SEARCH_QUERY_GUIDANCE = '검색어를 2~30자로 입력해 주세요.'

export function isValidSearchQuery(query: string) {
  return query.length >= 2 && query.length <= 30
}

export function fetchChannelSearch(q: string, offset: number, signal?: AbortSignal): Promise<ChannelSearchPage> {
  const params = new URLSearchParams({ q, offset: String(offset) })
  return api<ChannelSearchPage>(`/search/channels?${params}`, { signal })
}
