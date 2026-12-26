import type { SocialProvider } from './auth.ts'
import { api } from './client.ts'

export type Role = 'MEMBER' | 'STREAMER' | 'OPERATOR'

export interface SignUpRequest {
  email: string
  password: string
  nickname: string
}

export interface MemberResponse {
  id: number
  // 소셜 계정으로 가입한 회원은 null
  email: string | null
  nickname: string
  role: Role
}

// 내 정보 조회에만 있는 값. profileImage는 내 채널의 프로필 이미지 이름, 채널이 없거나 올린 것이 없으면 null(#177)
export interface MyInfoResponse extends MemberResponse {
  profileImage: string | null
}

export function signUp(req: SignUpRequest): Promise<MemberResponse> {
  return api<MemberResponse>('/members', { method: 'POST', body: JSON.stringify(req) })
}

// 로그인하지 않았으면 401(ApiError)
export function fetchMe(): Promise<MyInfoResponse> {
  return api<MyInfoResponse>('/members/me')
}

// 다른 회원이 쓰는 닉네임이면 409
export function changeNickname(nickname: string): Promise<MemberResponse> {
  return api<MemberResponse>('/members/me/nickname', { method: 'PUT', body: JSON.stringify({ nickname }) })
}

export interface ChangePasswordRequest {
  currentPassword: string
  newPassword: string
}

// 현재 비밀번호가 틀리면 400(MEMBER_PASSWORD_MISMATCH). 성공하면 다른 기기의 로그인이 풀린다
export function changePassword(req: ChangePasswordRequest): Promise<void> {
  return api<void>('/members/me/password', { method: 'PUT', body: JSON.stringify(req) })
}

export function fetchLinkedSocial(): Promise<{ linked: SocialProvider[] }> {
  throw new Error('not implemented')
}

export function startSocialLink(provider: SocialProvider, currentPassword?: string): Promise<{ url: string }> {
  void [provider, currentPassword]
  throw new Error('not implemented')
}

export function unlinkSocial(provider: SocialProvider, currentPassword?: string): Promise<void> {
  void [provider, currentPassword]
  throw new Error('not implemented')
}
