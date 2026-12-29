import { api } from './client.ts'
import type { PaymentMethod } from './points.ts'

export interface HistoryMonth {
  year: number
  month: number
}

export interface HistoryPage<T> {
  items: T[]
  hasMore: boolean
}

export interface ChargeHistoryItem {
  id: string
  chargedAt: string
  amount: number
  balanceAfter: number | null
  paymentId: string | null
  method: PaymentMethod | 'FREE'
  status: 'CREDITED' | 'CANCELLING' | 'CANCELLED' | 'REJECTING' | 'REJECTED'
  cancellable: boolean
  cancelFailed: boolean
}

export interface DonationHistoryItem {
  id: number
  donatedAt: string
  amount: number
  channelId: number
  channelName: string
  message: string | null
}

export interface ReceivedDonationItem {
  id: number
  donatedAt: string
  donorNickname: string
  amount: number
  message: string | null
}

// 한국 시간의 한 달 동안 받은 후원
export interface MonthlyDonationItem {
  month: number
  count: number
  points: number
}

export interface EarningsResponse {
  earnedPoints: number
}

export function fetchChargeHistory(
  period: HistoryMonth,
  cursor?: string,
  signal?: AbortSignal,
): Promise<HistoryPage<ChargeHistoryItem>> {
  const params = historyParams(period)
  if (cursor !== undefined) params.set('cursor', cursor)
  return api<HistoryPage<ChargeHistoryItem>>(`/me/points/charges?${params}`, { signal })
}

export function fetchDonationHistory(
  period: HistoryMonth,
  beforeId?: number,
  signal?: AbortSignal,
): Promise<HistoryPage<DonationHistoryItem>> {
  return api<HistoryPage<DonationHistoryItem>>(`/me/points/donations?${historyParams(period, beforeId)}`, { signal })
}

export function fetchStudioEarnings(signal?: AbortSignal): Promise<EarningsResponse> {
  return api<EarningsResponse>('/studio/earnings', { signal })
}

export function fetchReceivedDonations(
  period: HistoryMonth,
  beforeId?: number,
  signal?: AbortSignal,
): Promise<HistoryPage<ReceivedDonationItem>> {
  return api<HistoryPage<ReceivedDonationItem>>(`/studio/donations?${historyParams(period, beforeId)}`, { signal })
}

// 후원을 받은 달만, 늦은 달부터
export function fetchMonthlyDonations(year: number, signal?: AbortSignal): Promise<HistoryPage<MonthlyDonationItem>> {
  return api<HistoryPage<MonthlyDonationItem>>(`/studio/donations/monthly?year=${year}`, { signal })
}

function historyParams({ year, month }: HistoryMonth, beforeId?: number) {
  const params = new URLSearchParams({ year: String(year), month: String(month) })
  if (beforeId !== undefined) params.set('beforeId', String(beforeId))
  return params
}
