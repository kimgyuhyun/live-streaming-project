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

export function fetchChatRestrictions(
  _offset: number,
  _nickname: string,
  _signal?: AbortSignal,
  _expectedMemberId?: number,
): Promise<ChatRestrictionsResponse> {
  throw new Error('not implemented')
}

export function restrictMember(_request: RestrictMemberRequest): Promise<ChatRestrictionItem> {
  throw new Error('not implemented')
}

export function releaseMember(_memberId: number): Promise<void> {
  throw new Error('not implemented')
}
