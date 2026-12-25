import { useMutation } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { Link, useNavigate } from 'react-router'
import { errorMessage } from '../api/client.ts'
import { signUp } from '../api/members.ts'
import AuthCard from '../components/AuthCard.tsx'
import SocialLoginButtons from '../components/SocialLoginButtons.tsx'
import { signUpOpenIn, useSocialLoginOptions } from '../components/useSocialLoginOptions.ts'
import form from '../styles/form.module.css'

function SignUpPage() {
  const signUpOpen = signUpOpenIn(useSocialLoginOptions())

  return (
    <AuthCard
      title="회원가입"
      footer={<Link to="/login">이미 계정이 있으신가요? 로그인</Link>}
    >
      {signUpOpen === false && <p role="status">지금은 회원가입을 받지 않습니다</p>}
      {signUpOpen && <SignUpForm />}
      {/* 조회가 끝난 뒤에 붙이면 안 된다. 실패한 조회는 새로 붙는 부품이 다시 부르므로 양식이 사라졌다 나타나기를 되풀이한다 */}
      {signUpOpen !== false && <SocialLoginButtons />}
    </AuthCard>
  )
}

function SignUpForm() {
  const navigate = useNavigate()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [nickname, setNickname] = useState('')

  const mutation = useMutation({
    mutationFn: signUp,
    onSuccess: () => navigate('/login'),
  })

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    mutation.mutate({ email, password, nickname })
  }

  return (
    <form className={form.form} onSubmit={handleSubmit}>
      <label className={form.field}>
        이메일
        <input
          className={form.input}
          type="email"
          value={email}
          onChange={(e) => setEmail(e.target.value)}
          required
        />
      </label>
      <label className={form.field}>
        비밀번호
        <input
          className={form.input}
          type="password"
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          required
        />
      </label>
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
        회원가입
      </button>
    </form>
  )
}

export default SignUpPage
