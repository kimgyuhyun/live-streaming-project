import { api } from './client.ts'
import type { DateRange } from '../pages/analyticsRange.ts'

export interface LiveAnalyticsBroadcast {
  broadcastId: number
  startedAt: string
  endedAt: string | null
  durationSeconds: number
  donationCount: number
  donationPoints: number
  peakViewers: number | null
  averageViewers: number | null
  watchSeconds: number | null
  chatParticipants: number | null
  viewers: number | null
  plays: number | null
  averageWatchSeconds: number | null
  retentionPercent: number | null
  chatPercent: number | null
}

export interface LiveAnalyticsResponse {
  broadcastCount: number
  totalSeconds: number
  donationCount: number
  donationPoints: number
  broadcasts: LiveAnalyticsBroadcast[]
  peakViewers: number | null
  averageViewers: number | null
  watchSeconds: number | null
  chatParticipants: number | null
  viewers: number | null
  plays: number | null
  retentionPercent: number | null
  chatPercent: number | null
}

export function fetchLiveAnalytics({ from, to }: DateRange, signal?: AbortSignal): Promise<LiveAnalyticsResponse> {
  const params = new URLSearchParams({ from, to })
  return api<LiveAnalyticsResponse>(`/studio/analytics/live?${params}`, { signal })
}
