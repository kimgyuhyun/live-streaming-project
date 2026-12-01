export interface HistoryMonth {
  year: number
  month: number
}

export interface HistoryPage<T> {
  items: T[]
  hasMore: boolean
}

export interface ChargeHistoryItem {
  id: number
  chargedAt: string
  amount: number
  balanceAfter: number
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

export interface EarningsResponse {
  earnedPoints: number
}

export function fetchChargeHistory(
  period: HistoryMonth,
  beforeId?: number,
  signal?: AbortSignal,
): Promise<HistoryPage<ChargeHistoryItem>> {
  return api<HistoryPage<ChargeHistoryItem>>(`/me/points/charges?${historyParams(period, beforeId)}`, { signal })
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
import { api } from './client.ts'


function historyParams({ year, month }: HistoryMonth, beforeId?: number) {
  const params = new URLSearchParams({ year: String(year), month: String(month) })
  if (beforeId !== undefined) params.set('beforeId', String(beforeId))
  return params
}
