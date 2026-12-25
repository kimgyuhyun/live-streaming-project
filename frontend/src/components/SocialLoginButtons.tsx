import { useMutation } from '@tanstack/react-query'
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

// 켜진 회사의 버튼만 보인다. 하나도 없거나 조회가 실패하면 구역을 그리지 않는다
function SocialLoginButtons() {
  const options = useSocialLoginOptions()
  const mutation = useMutation({
    mutationFn: (provider: SocialProvider) => startSocialLogin(provider),
    onSuccess: ({ url }) => window.location.assign(url),
  })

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
            disabled={mutation.isPending}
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
