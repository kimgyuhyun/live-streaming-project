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
  methods: PaymentMethod[]
  freeCharge: boolean
}

export type PaymentMethod = 'KAKAOPAY' | 'TOSSPAYMENTS' | 'NICEPAYMENTS'
export type PaymentStatus = 'READY' | 'FAILED' | 'EXPIRED' | 'CREDITED' | 'CANCELLING' | 'CANCELLED' | 'REJECTING' | 'REJECTED'

export interface StartPaymentResponse {
  paymentId: string
  amount: number
  orderName: string
  storeId: string
  channelKey: string
}

export interface PaymentCompletionResponse {
  paymentId: string
  status: PaymentStatus
  amount: number
  balance: number
  rejectReason: 'LIMIT' | 'MISMATCH' | null
}

export type PaymentCancellationResponse = Omit<PaymentCompletionResponse, 'rejectReason'>

export function cancelPayment(paymentId: string, key: string): Promise<PaymentCancellationResponse> {
  return postPointRequest<PaymentCancellationResponse>(`/me/points/payments/${encodeURIComponent(paymentId)}/cancel`, undefined, key)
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

export function startPayment(amount: number, method: PaymentMethod, key: string): Promise<StartPaymentResponse> {
  return postPointRequest<StartPaymentResponse>('/me/points/payments', { amount, method }, key)
}

export function completePayment(paymentId: string): Promise<PaymentCompletionResponse> {
  return api<PaymentCompletionResponse>(`/me/points/payments/${encodeURIComponent(paymentId)}/complete`, { method: 'POST' })
}
