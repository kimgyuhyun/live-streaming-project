import { api } from './client.ts'

export interface DonationAlertSettings {
  soundEnabled: boolean
  soundVolume: number
  ttsEnabled: boolean
  ttsVolume: number
  ttsRate: 'NORMAL' | 'FAST' | 'FASTER'
}

export function fetchAlertSettings(channelId: number): Promise<DonationAlertSettings> {
  return api<DonationAlertSettings>(`/channels/${channelId}/alert-settings`, { cache: 'no-store' })
}

export function saveAlertSettings(settings: DonationAlertSettings): Promise<DonationAlertSettings> {
  return api<DonationAlertSettings>('/studio/alert-settings', { method: 'PUT', body: JSON.stringify(settings) })
}
