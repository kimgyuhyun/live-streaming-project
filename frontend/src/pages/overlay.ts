import { useEffect } from 'react'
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

export function pickKoreanVoice(_voices: SpeechSynthesisVoice[]): SpeechSynthesisVoice | undefined {
  throw new Error('not implemented')
}

export function donationSpeech(_donation: ChatDonationMessage): string {
  throw new Error('not implemented')
}
