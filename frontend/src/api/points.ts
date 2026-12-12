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
  throw new Error('not implemented')
}

// 내 보유 포인트. 계정이 없으면 0. 비로그인이면 401(ApiError)
export function fetchPointBalance(): Promise<PointBalanceResponse> {
  return api<PointBalanceResponse>('/me/points')
}

// 충전. 201 {amount, balance}. 규칙 위반 400 INVALID_INPUT, 상한 초과 409 POINT_BALANCE_LIMIT(ApiError).
// key는 누를 때 만든 Idempotency-Key(#74). 같은 키로 다시 보내면 처음 결과를 돌려받는다
export function chargePoints(amount: number, key: string): Promise<ChargeResponse> {
  return postPointRequest<ChargeResponse>('/me/points/charges', { amount }, key)
}
