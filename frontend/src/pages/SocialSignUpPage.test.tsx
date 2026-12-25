import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { signUpWithSocial } from '../api/auth.ts'
import { ApiError } from '../api/client.ts'
import SocialSignUpPage from './SocialSignUpPage.tsx'

vi.mock('../api/auth.ts', () => ({ signUpWithSocial: vi.fn() }))

afterEach(() => {
  cleanup()
  vi.resetAllMocks()
})

const MEMBER = { id: 3, email: null, nickname: '새이름', role: 'MEMBER' as const }

function LoginAddress() {
  return <p>로그인 화면 {useLocation().search}</p>
}

function renderPage() {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={['/signup/social']}>
        <Routes>
          <Route path="/" element={<p>메인 화면</p>} />
          <Route path="/login" element={<LoginAddress />} />
          <Route path="/signup/social" element={<SocialSignUpPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

function submit(nickname: string) {
  fireEvent.change(screen.getByLabelText('닉네임'), { target: { value: nickname } })
  fireEvent.click(screen.getByRole('button', { name: '가입하기' }))
}

describe('SocialSignUpPage', () => {
  it('should open the main page when the nickname is accepted', async () => {
    vi.mocked(signUpWithSocial).mockResolvedValue(MEMBER)
    renderPage()

    submit('새이름')

    expect(await screen.findByText('메인 화면')).not.toBeNull()
    expect(vi.mocked(signUpWithSocial).mock.calls[0][0]).toBe('새이름')
  })

  it('should show the duplicate message and accept another nickname when the nickname is taken', async () => {
    vi.mocked(signUpWithSocial)
      .mockRejectedValueOnce(
        new ApiError(409, { code: 'MEMBER_NICKNAME_DUPLICATED', message: '이미 사용 중인 닉네임입니다' }),
      )
      .mockResolvedValueOnce(MEMBER)
    renderPage()

    submit('있는이름')
    expect((await screen.findByRole('alert')).textContent).toBe('이미 사용 중인 닉네임입니다')
    submit('새이름')

    expect(await screen.findByText('메인 화면')).not.toBeNull()
  })

  it('should move to /login?social=expired when the waiting sign up has expired', async () => {
    vi.mocked(signUpWithSocial).mockRejectedValue(
      new ApiError(409, { code: 'SOCIAL_SIGNUP_EXPIRED', message: '이미 끝났거나 시간이 지난 요청입니다' }),
    )
    renderPage()

    submit('새이름')

    expect(await screen.findByText('로그인 화면 ?social=expired')).not.toBeNull()
  })
})
