export interface DonationAlertSettings {
  soundEnabled: boolean
  soundVolume: number
  ttsEnabled: boolean
  ttsVolume: number
  ttsRate: 'NORMAL' | 'FAST' | 'FASTER'
}

export function fetchAlertSettings(_channelId: number): Promise<DonationAlertSettings> {
  throw new Error('not implemented')
}

export function saveAlertSettings(_settings: DonationAlertSettings): Promise<DonationAlertSettings> {
  throw new Error('not implemented')
}
