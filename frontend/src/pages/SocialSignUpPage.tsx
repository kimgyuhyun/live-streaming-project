import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { Link, useNavigate } from 'react-router'
import { signUpWithSocial } from '../api/auth.ts'
import { ApiError, errorMessage } from '../api/client.ts'
import { enterAsMember } from '../api/enterAsMember.ts'
import AuthCard from '../components/AuthCard.tsx'
import form from '../styles/form.module.css'

function isExpired(e: unknown) {
  return e instanceof ApiError && (e.body as { code?: string } | null)?.code === 'SOCIAL_SIGNUP_EXPIRED'
}

// 처음 보는 소셜 계정으로 돌아왔을 때 닉네임만 정한다. 기다리는 가입이 있는지는 제출할 때 서버가 알려 준다
function SocialSignUpPage() {
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [nickname, setNickname] = useState('')

  const mutation = useMutation({
    mutationFn: signUpWithSocial,
    onSuccess: async () => {
      await enterAsMember(queryClient)
      navigate('/')
    },
    onError: (e) => {
      if (isExpired(e)) navigate('/login?social=expired', { replace: true })
    },
  })

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    mutation.mutate(nickname)
  }

  return (
    <AuthCard title="닉네임 정하기" footer={<Link to="/login">로그인 화면으로</Link>}>
      <form className={form.form} onSubmit={handleSubmit}>
        <label className={form.field}>
          닉네임
          <input className={form.input} value={nickname} onChange={(e) => setNickname(e.target.value)} required />
        </label>
        {mutation.isError && (
          <p className={form.error} role="alert">
            {errorMessage(mutation.error)}
          </p>
        )}
        <button className={form.button} type="submit" disabled={mutation.isPending}>
          가입하기
        </button>
      </form>
    </AuthCard>
  )
}

export default SocialSignUpPage
