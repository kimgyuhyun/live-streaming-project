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

export function fetchChargeHistory(
  _period: HistoryMonth,
  _beforeId?: number,
  _signal?: AbortSignal,
): Promise<HistoryPage<ChargeHistoryItem>> {
  throw new Error('not implemented')
}

export function fetchDonationHistory(
  _period: HistoryMonth,
  _beforeId?: number,
  _signal?: AbortSignal,
): Promise<HistoryPage<DonationHistoryItem>> {
  throw new Error('not implemented')
}
