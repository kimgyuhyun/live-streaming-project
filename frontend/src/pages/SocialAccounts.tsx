import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { useSearchParams } from 'react-router'
import type { SocialProvider } from '../api/auth.ts'
import { errorMessage } from '../api/client.ts'
import { fetchLinkedSocial, startSocialLink, unlinkSocial } from '../api/members.ts'
import { SOCIAL_PROVIDERS } from '../components/socialProviders.ts'
import { useSocialLoginOptions } from '../components/useSocialLoginOptions.ts'
import { useSocialStart } from '../components/useSocialStart.ts'
import form from '../styles/form.module.css'
import styles from './SocialAccounts.module.css'

interface Props {
  memberId: number
  // 비밀번호가 있는 회원은 현재 비밀번호로 확인한다. 없는 회원은 서버가 로그인한 지 10분이 지났는지 본다
  hasPassword: boolean
}

type Action = '연결' | '해제'

interface Request {
  provider: SocialProvider
  password?: string
}

// 켜진 회사와 이미 연결한 회사만 보인다. 꺼진 회사도 연결했으면 해제할 수 있어야 한다
function SocialAccounts({ memberId, hasPassword }: Props) {
  const queryClient = useQueryClient()
  const [, setSearchParams] = useSearchParams()
  // 누른 버튼의 동작을 함께 기억한다. 비밀번호를 넣는 사이 목록이 바뀌어도 연결하려던 것이 해제로 바뀌지 않게 한다
  const [asking, setAsking] = useState<{ provider: SocialProvider; action: Action } | null>(null)
  const options = useSocialLoginOptions()
  const queryKey = ['linkedSocial', memberId]
  const linked = useQuery({ queryKey, queryFn: () => fetchLinkedSocial(), retry: false })
  const start = useSocialStart(({ provider, password }: Request) => startSocialLink(provider, password))
  const unlink = useMutation({
    mutationFn: ({ provider, password }: Request) => unlinkSocial(provider, password),
    onSuccess: () => {
      setAsking(null)
      // 방금 연결하고 돌아온 주소면 "연결했습니다" 안내가 남아 있다
      setSearchParams({}, { replace: true })
      return queryClient.invalidateQueries({ queryKey })
    },
  })

  if (linked.data === undefined) {
    return linked.isError ? (
      <section className={styles.section}>
        <h2>소셜 계정</h2>
        <p className={form.error} role="alert">
          {errorMessage(linked.error)}
        </p>
      </section>
    ) : null
  }

  const linkedProviders = linked.data.linked
  const isLinked = (provider: SocialProvider) => linkedProviders.includes(provider)
  const rows = SOCIAL_PROVIDERS.filter(({ id }) => isLinked(id) || options.data?.providers.includes(id))
  // 꺼진 회사를 해제하면 줄이 사라져도 결과는 알린다
  if (rows.length === 0 && !unlink.isSuccess) return null

  const busy = start.blocked || unlink.isPending
  const error = start.error ?? unlink.error

  function request(provider: SocialProvider, action: Action, password?: string) {
    start.reset()
    unlink.reset()
    if (action === '해제') unlink.mutate({ provider, password })
    // 다른 기기에서 이미 연결했으면 목록이 옛것이다
    else start.mutate({ provider, password }, { onError: () => queryClient.invalidateQueries({ queryKey }) })
  }

  function choose(provider: SocialProvider, action: Action) {
    if (!hasPassword) {
      request(provider, action)
      return
    }
    start.reset()
    unlink.reset()
    setAsking({ provider, action })
  }

  return (
    <section className={styles.section}>
      <h2>소셜 계정</h2>
      <ul>
        {rows.map(({ id, name }) => {
          const action = isLinked(id) ? '해제' : '연결'
          return (
            <li key={id}>
              <div className={styles.row}>
                <span>{name}</span>
                <span className={styles.state}>{isLinked(id) ? '연결됨' : '연결 안 됨'}</span>
                <button
                  className={form.button}
                  type="button"
                  aria-label={`${name} ${action}`}
                  disabled={busy}
                  onClick={() => choose(id, action)}
                >
                  {action}
                </button>
              </div>
              {asking?.provider === id && (
                <PasswordConfirm
                  busy={busy}
                  onConfirm={(password) => request(id, asking.action, password)}
                  onCancel={() => setAsking(null)}
                />
              )}
            </li>
          )
        })}
      </ul>
      {error && (
        <p className={form.error} role="alert">
          {errorMessage(error)}
        </p>
      )}
      {unlink.isSuccess && <p role="status">연결을 해제했습니다. 다른 기기에서는 로그아웃됩니다</p>}
    </section>
  )
}

interface PasswordConfirmProps {
  busy: boolean
  onConfirm: (password: string) => void
  onCancel: () => void
}

function PasswordConfirm({ busy, onConfirm, onCancel }: PasswordConfirmProps) {
  const [password, setPassword] = useState('')

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    onConfirm(password)
  }

  return (
    <form className={`${form.form} ${styles.confirm}`} onSubmit={handleSubmit}>
      <label className={form.field}>
        현재 비밀번호
        <input
          className={form.input}
          type="password"
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          required
        />
      </label>
      <div className={styles.actions}>
        <button className={form.button} type="submit" disabled={busy}>
          확인
        </button>
        <button className={form.button} type="button" disabled={busy} onClick={onCancel}>
          취소
        </button>
      </div>
    </form>
  )
}

export default SocialAccounts
