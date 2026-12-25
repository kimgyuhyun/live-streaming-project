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
  throw new Error('not implemented')
}

export function startSocialLogin(_provider: SocialProvider): Promise<{ url: string }> {
  throw new Error('not implemented')
}

export function signUpWithSocial(_nickname: string): Promise<MemberResponse> {
  throw new Error('not implemented')
}
