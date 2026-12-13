import { api } from './client.ts'
import { postPointRequest } from './pointRequest.ts'

// 보유 포인트·충전(#72, PRD donation 작은 결정)

export interface PointBalanceResponse {
  balance: number
}

export interface ChargeResponse {
  amount: number
  balance: number
}

export interface ChargeOptionsResponse {
  methods: string[]
  freeCharge: boolean
}

export function fetchChargeOptions(): Promise<ChargeOptionsResponse> {
  return api<ChargeOptionsResponse>('/me/points/charge-options')
}

// 내 보유 포인트. 계정이 없으면 0. 비로그인이면 401(ApiError)
export function fetchPointBalance(): Promise<PointBalanceResponse> {
  return api<PointBalanceResponse>('/me/points')
}

// 무료 충전. 201 {amount, balance}. 꺼져 있으면 404 FREE_CHARGE_DISABLED(ApiError).
// key는 누를 때 만든 Idempotency-Key(#74). 같은 키로 다시 보내면 처음 결과를 돌려받는다
export function chargePoints(amount: number, key: string): Promise<ChargeResponse> {
  return postPointRequest<ChargeResponse>('/me/points/charges', { amount }, key)
}
