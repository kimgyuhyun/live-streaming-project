// 후원 규칙(확정 사양 8절). 서버도 같은 규칙으로 거부하지만, 화면에서 먼저 알려 준다

export const DONATION_MIN = 100
export const DONATION_UNIT = 100
export const MESSAGE_MAX = 100
export const INSUFFICIENT = '보유 포인트가 부족합니다'

// 문제가 없으면 null, 있으면 화면에 보일 문구
export function donationError(amount: number, balance: number): string | null {
  if (amount < DONATION_MIN) return '100포인트 이상 후원할 수 있습니다.'
  if (amount % DONATION_UNIT !== 0) return '100포인트 단위로 후원할 수 있습니다.'
  if (amount > balance) return INSUFFICIENT
  return null
}

// 채팅과 같은 정리: 제어 문자는 공백으로, 앞뒤 공백은 뺀다
export function normalizeMessage(text: string): string {
  return text.replace(/\p{Cc}/gu, ' ').trim()
}

// 보이는 글자가 하나라도 있는가. 서버의 MessageText.hasVisibleText와 같은 목록이다
export function hasVisibleText(text: string): boolean {
  return /[^\s\p{Z}\p{Cc}\p{Cf}\u034F\u17B4\u17B5\u180B-\u180F\uFE00-\uFE0F\u{E0100}-\u{E01EF}\u115F\u1160\u3164\uFFA0\u2800\u{1D159}]/u.test(text)
}

// 보이는 글자 수(이모지 하나는 여러 코드 포인트여도 한 글자). 서버는 BreakIterator로 같은 기준을 쓴다
export function visibleLength(text: string): number {
  return [...new Intl.Segmenter('ko', { granularity: 'grapheme' }).segment(text)].length
}

// 정리한 뒤 0~100자. 문제가 없으면 null
export function messageError(text: string): string | null {
  return visibleLength(normalizeMessage(text)) > MESSAGE_MAX ? '메시지는 100자까지 쓸 수 있습니다.' : null
}

// 이 채널을 누가 보는가. 팔로우 여부 응답의 401은 비로그인, 400은 내 채널
export type Viewer = 'loggedOut' | 'own' | 'member'
export type DonateButtonState = 'hidden' | 'login' | 'disabled' | 'open'

// 내 채널이면 버튼이 없다. 오프라인이면 누가 보든 눌리지 않는다. 그다음 비로그인은 로그인 화면으로
export function donateButtonState(viewer: Viewer, live: boolean): DonateButtonState {
  if (viewer === 'own') return 'hidden'
  if (!live) return 'disabled'
  if (viewer === 'loggedOut') return 'login'
  return 'open'
}
