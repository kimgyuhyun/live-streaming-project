import { api } from './client.ts'
import { postPointRequest } from './pointRequest.ts'

// 후원(#73, PRD donation 작은 결정)

export interface DonationResponse {
  donationId: number
  amount: number
  balance: number
}

export interface DonationSummary {
  count: number
  points: number
}

export function fetchDonationSummary(signal?: AbortSignal): Promise<DonationSummary | null> {
  return api<DonationSummary | null>('/studio/broadcast/donation-summary', { signal })
}

// 후원. 201 {donationId, amount, balance}. 규칙 위반 400 INVALID_INPUT, 내 채널 400 DONATION_OWN_CHANNEL,
// 없는 채널 404, 방송 중 아님 409 DONATION_NOT_LIVE, 보유 부족 409 POINT_INSUFFICIENT(ApiError).
// key는 누를 때 만든 Idempotency-Key(#74). 같은 키로 다시 보내면 처음 결과를 돌려받는다
export function donate(channelId: number, amount: number, message: string, key: string): Promise<DonationResponse> {
  return postPointRequest<DonationResponse>(`/channels/${channelId}/donations`, { amount, message }, key)
}
