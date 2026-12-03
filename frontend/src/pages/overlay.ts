import { useEffect } from 'react'
import { fetchAlertSettings, type DonationAlertSettings } from '../api/donationAlertSettings.ts'
import type { ChatDonationMessage } from '../components/useChat.ts'

// 오버레이 페이지가 떠 있는 동안 <html data-overlay>를 붙여 바탕을 투명하게 한다(styles/global.css)
export function useTransparentPage() {
  useEffect(() => {
    document.documentElement.dataset.overlay = ''
    return () => {
      delete document.documentElement.dataset.overlay
    }
  }, [])
}

// TTS 속도 이름 → speechSynthesis rate
export const TTS_RATES = { normal: 1, fast: 1.3, faster: 1.6 } as const
export type TtsRate = keyof typeof TTS_RATES

export const DEFAULT_ALERT_SETTINGS: DonationAlertSettings = {
  soundEnabled: true, soundVolume: 70, ttsEnabled: true, ttsVolume: 70, ttsRate: 'NORMAL',
}

export function fetchPlaybackSettings(channelId: number): Promise<DonationAlertSettings> {
  return fetchAlertSettings(channelId).catch(() => DEFAULT_ALERT_SETTINGS)
}

export function pickKoreanVoice(voices: SpeechSynthesisVoice[]): SpeechSynthesisVoice | undefined {
  const korean = voices.filter((voice) => /^ko(?:-|$)/i.test(voice.lang))
  return korean.find((voice) => voice.name.startsWith('Google')) ?? korean[0]
}

export function donationSpeech(donation: ChatDonationMessage): string {
  const title = `${donation.nickname}님이 ${donation.amount.toLocaleString('ko-KR')}P 후원`
  return donation.text ? `${title}. ${donation.text}` : title
}

export function supportsSpeech(): boolean {
  return typeof window.speechSynthesis !== 'undefined' && typeof window.SpeechSynthesisUtterance !== 'undefined'
}

export function donationUtterance(text: string, settings: DonationAlertSettings): SpeechSynthesisUtterance {
  const utterance = new SpeechSynthesisUtterance(text)
  utterance.lang = 'ko-KR'
  utterance.volume = settings.ttsVolume / 100
  utterance.rate = TTS_RATES[settings.ttsRate.toLowerCase() as TtsRate]
  const voice = pickKoreanVoice(speechSynthesis.getVoices())
  if (voice) utterance.voice = voice
  return utterance
}
