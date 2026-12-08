import type { DateRange } from '../pages/analyticsRange.ts'

export interface LiveAnalyticsBroadcast {
  broadcastId: number
  startedAt: string
  endedAt: string | null
  durationSeconds: number
  donationCount: number
  donationPoints: number
}

export interface LiveAnalyticsResponse {
  broadcastCount: number
  totalSeconds: number
  donationCount: number
  donationPoints: number
  broadcasts: LiveAnalyticsBroadcast[]
}

export function fetchLiveAnalytics(_range: DateRange, _signal?: AbortSignal): Promise<LiveAnalyticsResponse> {
  throw new Error('not implemented')
}
