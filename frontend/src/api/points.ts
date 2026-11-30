import { api } from './client.ts'

// 보유 포인트·충전(#72, PRD donation 작은 결정)

export interface PointBalanceResponse {
  balance: number
}

export interface ChargeResponse {
  amount: number
  balance: number
}

// 내 보유 포인트. 계정이 없으면 0. 비로그인이면 401(ApiError)
export function fetchPointBalance(): Promise<PointBalanceResponse> {
  return api<PointBalanceResponse>('/me/points')
}

// 충전. 201 {amount, balance}. 규칙 위반 400 INVALID_INPUT, 상한 초과 409 POINT_BALANCE_LIMIT(ApiError)
export function chargePoints(amount: number): Promise<ChargeResponse> {
  return api<ChargeResponse>('/me/points/charges', { method: 'POST', body: JSON.stringify({ amount }) })
}
