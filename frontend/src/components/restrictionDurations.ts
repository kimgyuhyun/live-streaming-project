import type { RestrictionDuration } from '../api/chatRestrictions.ts'

// 활동 제한 화면과 채팅 칸의 팝업이 같은 기간을 고르게 한다
export const RESTRICTION_DURATIONS: { value: RestrictionDuration; label: string }[] = [
  { value: 'TEN_MINUTES', label: '10분' },
  { value: 'ONE_DAY', label: '1일' },
  { value: 'SEVEN_DAYS', label: '7일' },
  { value: 'PERMANENT', label: '영구' },
]
