import { api } from './client.ts'
import type { MemberResponse } from './members.ts'

export interface LoginRequest {
  email: string
  password: string
}

export function login(req: LoginRequest): Promise<MemberResponse> {
  return api<MemberResponse>('/auth/login', { method: 'POST', body: JSON.stringify(req) })
}

export async function logout(): Promise<void> {
  await api<null>('/auth/logout', { method: 'POST' })
}

export type SocialProvider = 'GOOGLE' | 'KAKAO' | 'NAVER'

export interface SocialLoginOptions {
  // 등록 값이 있어 켜진 회사
  providers: SocialProvider[]
  signupEnabled: boolean
}

export function fetchSocialLoginOptions(): Promise<SocialLoginOptions> {
  return api<SocialLoginOptions>('/auth/social')
}

// 옮겨 갈 회사 로그인 화면의 주소를 받는다
export function startSocialLogin(provider: SocialProvider): Promise<{ url: string }> {
  return api<{ url: string }>(`/auth/social/${provider.toLowerCase()}/start`, { method: 'POST' })
}

// 회사 로그인을 마친 뒤 닉네임을 정해 가입하고 로그인한다. 기다리는 가입이 없으면 409(SOCIAL_SIGNUP_EXPIRED)
export function signUpWithSocial(nickname: string): Promise<MemberResponse> {
  return api<MemberResponse>('/auth/social/signup', { method: 'POST', body: JSON.stringify({ nickname }) })
}
