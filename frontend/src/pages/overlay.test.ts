import { describe, expect, it } from 'vitest'
import { donationSpeech, pickKoreanVoice } from './overlay.ts'

const mark = (name: string, lang: string) => ({ name, lang } as SpeechSynthesisVoice)

describe('pickKoreanVoice', () => {
  it('should choose the first Korean voice when no Korean Google voice is available', () => {
    const first = mark('Microsoft Heami', 'ko-KR')
    const voices = [mark('Google US English', 'en-US'), first, mark('Second', 'ko')]

    expect(pickKoreanVoice(voices)).toBe(first)
  })

  it('should leave the voice unspecified when no Korean voice is available', () => {
    expect(pickKoreanVoice([mark('Google US English', 'en-US')])).toBeUndefined()
    expect(pickKoreanVoice([])).toBeUndefined()
  })
})

describe('donationSpeech', () => {
  it('should format only the nickname and amount when the message is empty', () => {
    expect(donationSpeech({ type: 'DONATION', nickname: '철수', amount: 1000, text: '', badge: null }))
      .toBe('철수님이 1,000P 후원')
  })
})
