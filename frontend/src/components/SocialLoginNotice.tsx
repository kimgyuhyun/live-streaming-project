import { useSearchParams } from 'react-router'
import form from '../styles/form.module.css'

const MESSAGE: Record<string, string> = {
  cancelled: '소셜 로그인을 취소했습니다',
  expired: '이미 끝났거나 시간이 지난 요청입니다',
  already_linked: '이미 다른 계정에 연결된 소셜 계정입니다',
  signup_closed: '지금은 회원가입을 받지 않습니다',
  failed: '소셜 로그인에 실패했습니다. 다시 시도해 주세요',
}

// 회사 로그인에서 돌아왔을 때 주소의 ?social= 결과를 알린다. 모르는 값이면 아무것도 그리지 않는다
function SocialLoginNotice() {
  const [params] = useSearchParams()
  const reason = params.get('social')
  if (reason === 'linked') return <p role="status">소셜 계정을 연결했습니다</p>
  if (reason === null || !Object.hasOwn(MESSAGE, reason)) return null
  return (
    <p className={form.error} role="alert">
      {MESSAGE[reason]}
    </p>
  )
}

export default SocialLoginNotice
