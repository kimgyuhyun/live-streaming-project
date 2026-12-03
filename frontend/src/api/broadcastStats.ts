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

export function fetchBroadcastStats(_signal?: AbortSignal): Promise<BroadcastStats | null> {
  throw new Error('not implemented')
}
