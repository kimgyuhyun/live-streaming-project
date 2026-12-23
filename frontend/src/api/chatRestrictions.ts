import { api } from './client.ts'

export type RestrictionDuration = 'TEN_MINUTES' | 'ONE_DAY' | 'SEVEN_DAYS' | 'PERMANENT'

// 스튜디오 화면은 nickname으로, 채팅 칸은 memberId로 막는다(PRD chat C5)
export type RestrictMemberRequest = ({ nickname: string } | { memberId: number }) & {
  duration: RestrictionDuration
  reason: string
}

// 활동 제한 목록 한 줄. expiresAt이 null이면 영구다
export interface ChatRestrictionItem {
  memberId: number
  nickname: string
  reason: string | null
  restrictedAt: string
  expiresAt: string | null
}

export interface ChatRestrictionsResponse {
  items: ChatRestrictionItem[]
  hasMore: boolean
}

// 내 채널에서 지금 막혀 있는 회원을 최근에 막은 순으로 offset부터 20개
export function fetchChatRestrictions(
  offset: number,
  nickname: string,
  signal?: AbortSignal,
  expectedMemberId?: number,
): Promise<ChatRestrictionsResponse> {
  const params = new URLSearchParams({ offset: String(offset), nickname })
  const headers = expectedMemberId === undefined ? undefined : { 'X-Studio-Member-Id': String(expectedMemberId) }
  return api<ChatRestrictionsResponse>(`/studio/chat-restrictions?${params}`, { signal, headers })
}

// 이미 막힌 회원이면 지금부터 새 기간으로 바뀐다
export function restrictMember(request: RestrictMemberRequest): Promise<ChatRestrictionItem> {
  return api<ChatRestrictionItem>('/studio/chat-restrictions', { method: 'POST', body: JSON.stringify(request) })
}

// 막혀 있지 않아도 204
export async function releaseMember(memberId: number): Promise<void> {
  await api<null>(`/studio/chat-restrictions/${memberId}`, { method: 'DELETE' })
}
