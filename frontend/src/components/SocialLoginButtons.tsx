import { startSocialLogin, type SocialProvider } from '../api/auth.ts'
import { errorMessage } from '../api/client.ts'
import form from '../styles/form.module.css'
import tip from '../styles/tooltip.module.css'
import styles from './SocialLoginButtons.module.css'
import { SOCIAL_PROVIDERS } from './socialProviders.ts'
import { useSocialLoginOptions } from './useSocialLoginOptions.ts'
import { useSocialStart } from './useSocialStart.ts'

const CLASS_NAME: Record<SocialProvider, string> = {
  KAKAO: styles.kakao,
  NAVER: styles.naver,
  GOOGLE: styles.google,
}

// 켜진 회사의 버튼만 보인다. 하나도 없거나 조회가 실패하면 구역을 그리지 않는다
function SocialLoginButtons() {
  const options = useSocialLoginOptions()
  const start = useSocialStart((provider: SocialProvider) => startSocialLogin(provider))

  const enabled = SOCIAL_PROVIDERS.filter(({ id }) => options.data?.providers.includes(id))
  if (enabled.length === 0) return null

  return (
    <div className={styles.wrap}>
      <p className={styles.divider}>또는</p>
      <div className={styles.buttons}>
        {enabled.map(({ id, name, icon }) => (
          <button
            key={id}
            className={`${styles.button} ${CLASS_NAME[id]} ${tip.tooltip}`}
            type="button"
            aria-label={`${name}로 로그인`}
            data-tooltip={`${name}로 로그인`}
            disabled={start.blocked}
            onClick={() => start.mutate(id)}
          >
            <img className={styles.icon} src={icon} alt="" />
          </button>
        ))}
      </div>
      {start.error && (
        <p className={form.error} role="alert">
          {errorMessage(start.error)}
        </p>
      )}
    </div>
  )
}

export default SocialLoginButtons
