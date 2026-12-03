import { api } from './client.ts'

export interface BroadcastStats {
  startedAt: string
  width: number | null
  height: number | null
  bitrateKbps: number | null
  viewers: number | null
  peakViewers: number | null
  averageViewers: number | null
  chatParticipants: number
}

export function fetchBroadcastStats(signal?: AbortSignal): Promise<BroadcastStats | null> {
  return api<BroadcastStats | null>('/studio/broadcast/stats', { signal })
}
