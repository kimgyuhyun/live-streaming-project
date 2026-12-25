import type { BroadcastSearchPage } from './search.ts'
import type { Category } from './categories.ts'
import { api } from './client.ts'

// 메인 화면 방송 목록(#41). 시청자 수 많은 순(같으면 먼저 시작한 순)으로 20개씩
export interface BroadcastItem {
  broadcastId: number
  channelId: number
  channelName: string
  // 방송 제목. 정한 적 없으면 "{채널 이름}의 방송"
  title: string
  // 집계가 멈춘 폴백이면 없다(시작 순 목록)
  viewerCount?: number
  startedAt: string
  category: Category | null
  tags: string[]
  // 채널의 프로필 이미지 이름. 올린 것이 없으면 null(#177)
  profileImage: string | null
  // 채널의 미리보기 이미지 이름. 올린 것이 없으면 null(#178)
  previewImage: string | null
}

// snapshot은 이 묶음을 꺼낸 판 번호. "더 보기"는 같은 번호로 묻는다. 폴백이면 null
export interface BroadcastListResponse {
  snapshot: number | null
  items: BroadcastItem[]
  hasMore: boolean
}

export interface BroadcastPageRequest {
  snapshot: number | null
  offset: number
}

// 인자가 없으면 첫 묶음(/broadcasts — nginx 1초 캐시 대상). 있으면 ?snapshot=&offset= (snapshot이 null이면 offset만)
export function fetchBroadcasts(request?: BroadcastPageRequest): Promise<BroadcastListResponse> {
  if (!request) return api<BroadcastListResponse>('/broadcasts')
  const params = new URLSearchParams()
  if (request.snapshot !== null) params.set('snapshot', String(request.snapshot))
  params.set('offset', String(request.offset))
  return api<BroadcastListResponse>(`/broadcasts?${params}`)
}

export type BroadcastSort = 'VIEWERS_DESC' | 'VIEWERS_ASC' | 'LATEST'

export type BroadcastExploreRequest = {
  categoryId?: number
  tags: string[]
  sort?: BroadcastSort
  cursor?: string | null
}

export function fetchBroadcastExplore(request: BroadcastExploreRequest, signal?: AbortSignal): Promise<BroadcastSearchPage> {
  const params = new URLSearchParams()
  if (request.categoryId !== undefined) params.set('categoryId', String(request.categoryId))
  for (const tag of request.tags) params.append('tag', tag)
  if (request.sort) params.set('sort', request.sort)
  if (request.cursor) params.set('cursor', request.cursor)
  return api<BroadcastSearchPage>(`/broadcasts/explore?${params}`, { signal })
}

// 방송이 있는 카테고리 한 줄(#165). 서버가 인기순으로 준다
export interface LiveCategory {
  categoryId: number
  name: string
  // 시청자 수 집계가 멈췄으면 없다(방송 수가 많은 순)
  viewerCount?: number
  liveCount: number
}

export function fetchLiveCategories(signal?: AbortSignal): Promise<LiveCategory[]> {
  return api<LiveCategory[]>('/broadcasts/categories', { signal })
}
