import { useMutation } from '@tanstack/react-query'
import { useEffect } from 'react'
import { startSocialLogin, type SocialProvider } from '../api/auth.ts'
import { errorMessage } from '../api/client.ts'
import googleIcon from '../assets/icons/social/google.svg'
import kakaoIcon from '../assets/icons/social/kakao.svg'
import naverIcon from '../assets/icons/social/naver.svg'
import form from '../styles/form.module.css'
import tip from '../styles/tooltip.module.css'
import styles from './SocialLoginButtons.module.css'
import { useSocialLoginOptions } from './useSocialLoginOptions.ts'

const PROVIDERS: { id: SocialProvider; name: string; icon: string; className: string }[] = [
  { id: 'KAKAO', name: '카카오', icon: kakaoIcon, className: styles.kakao },
  { id: 'NAVER', name: '네이버', icon: naverIcon, className: styles.naver },
  { id: 'GOOGLE', name: 'Google', icon: googleIcon, className: styles.google },
]

// 이 시간이 지나도 화면이 그대로면 회사 화면으로 옮기다 멈춘 것으로 본다. 짧으면 옮기는 중에 다시 누를 수 있다
const LEAVING_LIMIT_MILLIS = 10_000

// 켜진 회사의 버튼만 보인다. 하나도 없거나 조회가 실패하면 구역을 그리지 않는다
function SocialLoginButtons() {
  const options = useSocialLoginOptions()
  const mutation = useMutation({
    mutationFn: (provider: SocialProvider) => startSocialLogin(provider),
    onSuccess: ({ url }) => window.location.assign(url),
  })

  const { isSuccess, reset } = mutation

  // 회사 화면에서 뒤로 가기로 돌아오면 브라우저가 떠날 때의 화면을 되살린다. 막아 둔 버튼을 다시 연다
  useEffect(() => {
    const unblock = (e: PageTransitionEvent) => {
      if (e.persisted) reset()
    }
    window.addEventListener('pageshow', unblock)
    return () => window.removeEventListener('pageshow', unblock)
  }, [reset])

  // 사용자가 이동을 멈추면(정지, Esc) 알려 주는 이벤트가 없어 시간으로 연다
  useEffect(() => {
    if (!isSuccess) return
    const timer = setTimeout(reset, LEAVING_LIMIT_MILLIS)
    return () => clearTimeout(timer)
  }, [isSuccess, reset])

  const enabled = PROVIDERS.filter(({ id }) => options.data?.providers.includes(id))
  if (enabled.length === 0) return null

  return (
    <div className={styles.wrap}>
      <p className={styles.divider}>또는</p>
      <div className={styles.buttons}>
        {enabled.map(({ id, name, icon, className }) => (
          <button
            key={id}
            className={`${styles.button} ${className} ${tip.tooltip}`}
            type="button"
            aria-label={`${name}로 로그인`}
            data-tooltip={`${name}로 로그인`}
            // 답을 받은 뒤에도 회사 화면이 뜰 때까지 막는다. 다시 시작하면 먼저 받은 주소의 로그인이 끝나지 못한다
            disabled={mutation.isPending || isSuccess}
            onClick={() => mutation.mutate(id)}
          >
            <img className={styles.icon} src={icon} alt="" />
          </button>
        ))}
      </div>
      {mutation.isError && (
        <p className={form.error} role="alert">
          {errorMessage(mutation.error)}
        </p>
      )}
    </div>
  )
}

export default SocialLoginButtons
