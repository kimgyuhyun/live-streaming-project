// 후원 규칙(확정 사양 8절). 서버도 같은 규칙으로 거부하지만, 화면에서 먼저 알려 준다

export const DONATION_MIN = 100
export const DONATION_UNIT = 100
export const MESSAGE_MAX = 100
export const INSUFFICIENT = '보유 포인트가 부족합니다'

// 문제가 없으면 null, 있으면 화면에 보일 문구
export function donationError(amount: number, balance: number): string | null {
  void amount
  void balance
  throw new Error('not implemented')
}

// 채팅과 같은 정리: 제어 문자는 공백으로, 앞뒤 공백은 뺀다
export function normalizeMessage(text: string): string {
  void text
  throw new Error('not implemented')
}

// 보이는 글자 수(이모지 하나는 여러 코드 포인트여도 한 글자)
export function visibleLength(text: string): number {
  void text
  throw new Error('not implemented')
}

// 정리한 뒤 0~100자. 문제가 없으면 null
export function messageError(text: string): string | null {
  void text
  throw new Error('not implemented')
}

// 이 채널을 누가 보는가. 팔로우 여부 응답의 401은 비로그인, 400은 내 채널
export type Viewer = 'loggedOut' | 'own' | 'member'
export type DonateButtonState = 'hidden' | 'login' | 'disabled' | 'open'

export function donateButtonState(viewer: Viewer, live: boolean): DonateButtonState {
  void viewer
  void live
  throw new Error('not implemented')
}
