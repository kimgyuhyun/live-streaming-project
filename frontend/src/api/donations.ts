import { api } from './client.ts'

// 후원(#73, PRD donation 작은 결정)

export interface DonationResponse {
  donationId: number
  amount: number
  balance: number
}

// 후원. 201 {donationId, amount, balance}. 규칙 위반 400 INVALID_INPUT, 내 채널 400 DONATION_OWN_CHANNEL,
// 없는 채널 404, 방송 중 아님 409 DONATION_NOT_LIVE, 보유 부족 409 POINT_INSUFFICIENT(ApiError)
export function donate(channelId: number, amount: number, message: string): Promise<DonationResponse> {
  return api<DonationResponse>(`/channels/${channelId}/donations`, {
    method: 'POST',
    body: JSON.stringify({ amount, message }),
  })
}
