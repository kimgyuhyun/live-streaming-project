import type { SocialProvider } from '../api/auth.ts'
import googleIcon from '../assets/icons/social/google.svg'
import kakaoIcon from '../assets/icons/social/kakao.svg'
import naverIcon from '../assets/icons/social/naver.svg'

// 화면에 보이는 순서와 이름
export const SOCIAL_PROVIDERS: { id: SocialProvider; name: string; icon: string }[] = [
  { id: 'KAKAO', name: '카카오', icon: kakaoIcon },
  { id: 'NAVER', name: '네이버', icon: naverIcon },
  { id: 'GOOGLE', name: 'Google', icon: googleIcon },
]
