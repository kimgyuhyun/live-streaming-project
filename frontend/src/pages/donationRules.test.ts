import { describe, expect, it } from 'vitest'
import {
  donateButtonState, donationError, hasVisibleText, messageError, normalizeMessage, visibleLength,
} from './donationRules.ts'

describe('donationError', () => {
  it('should return null when the amount is a multiple of 100 within the balance', () => {
    expect(donationError(300, 1_000)).toBeNull()
  })

  it('should return null when the amount is exactly 100', () => {
    expect(donationError(100, 1_000)).toBeNull()
  })

  it('should return null when the amount equals the balance', () => {
    expect(donationError(1_000, 1_000)).toBeNull()
  })

  it('should ask for at least 100 points when the amount is 50', () => {
    expect(donationError(50, 1_000)).toBe('100포인트 이상 후원할 수 있습니다.')
  })

  it('should ask for 100-point units when the amount is 150', () => {
    expect(donationError(150, 1_000)).toBe('100포인트 단위로 후원할 수 있습니다.')
  })

  it('should return 보유 포인트가 부족합니다 when the amount is larger than the balance', () => {
    expect(donationError(1_100, 1_000)).toBe('보유 포인트가 부족합니다')
  })
})

describe('normalizeMessage', () => {
  it('should replace a line break with a space and trim surrounding spaces when the message has them', () => {
    expect(normalizeMessage('  안\n녕  ')).toBe('안 녕')
  })
})

describe('visibleLength', () => {
  it('should count a family emoji made of several code points as one character', () => {
    expect(visibleLength('👨‍👩‍👧‍👦')).toBe(1)
  })
})

describe('hasVisibleText', () => {
  it.each([
    '', ' ', '\n', '\u0000', '\u0085', '\u00A0', '\u3000', '\u2028',
    '\u00AD', '\u061C', '\u180E', '\u200B', '\u200D', '\u200E', '\u202E', '\u2060', '\uFEFF', '\u{E0067}', '\u{1D173}',
    '\u115F', '\u1160', '\u3164', '\uFFA0', '\u2800',
    '\uFE00', '\uFE0F', '\u{E0100}', '\u{E01EF}',
    '\u034F', '\u17B4', '\u17B5', '\u180B', '\u180F', '\u{1D159}',
    '\u200B\u3164 \n\uFE0F\u2800\u200D\u{E0100}',
  ])('should return false when every character is invisible (%#)', (text) => {
    expect(hasVisibleText(text)).toBe(false)
  })

  it.each([
    '👨\u200D👩\u200D👧\u200D👦', '❤\uFE0F', '1\uFE0F\u20E3',
    '🏴\u{E0067}\u{E0062}\u{E0065}\u{E006E}\u{E0067}\u{E007F}',
    '🇰🇷', '\u1112\u119E\u11AB', '\u115F\u1161', '.', 'مرحبا', 'สวัสดี', '\u200B\u3164가\u200B',
  ])('should return true when at least one character is visible (%#)', (text) => {
    expect(hasVisibleText(text)).toBe(true)
  })
})

describe('messageError', () => {
  it('should return null when the message has exactly 100 visible characters', () => {
    expect(messageError('가'.repeat(100))).toBeNull()
  })

  it('should return null when the message is empty', () => {
    expect(messageError('')).toBeNull()
  })

  it('should return an error when the message has 101 visible characters', () => {
    expect(messageError('가'.repeat(101))).toBe('메시지는 100자까지 쓸 수 있습니다.')
  })
})

describe('donateButtonState', () => {
  it('should open the popup when a member views a live channel', () => {
    expect(donateButtonState('member', true)).toBe('open')
  })

  it('should disable the button when a logged-out visitor views an offline channel', () => {
    expect(donateButtonState('loggedOut', false)).toBe('disabled')
  })

  it('should hide the button when the viewer owns an offline channel', () => {
    expect(donateButtonState('own', false)).toBe('hidden')
  })

  it('should send to login when a logged-out visitor views a live channel', () => {
    expect(donateButtonState('loggedOut', true)).toBe('login')
  })

  it('should hide the button when the viewer owns a live channel', () => {
    expect(donateButtonState('own', true)).toBe('hidden')
  })

  it('should disable the button when a member views an offline channel', () => {
    expect(donateButtonState('member', false)).toBe('disabled')
  })
})
