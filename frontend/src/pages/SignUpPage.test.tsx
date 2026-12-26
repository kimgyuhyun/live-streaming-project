import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { fetchSocialLoginOptions } from '../api/auth.ts'
import { ApiError } from '../api/client.ts'
import SignUpPage from './SignUpPage.tsx'

vi.mock('../api/auth.ts', () => ({ fetchSocialLoginOptions: vi.fn(), startSocialLogin: vi.fn() }))

afterEach(cleanup)

function renderSignUp() {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={['/signup']}>
        <SignUpPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

function typedValues() {
  return ['이메일', '비밀번호', '닉네임'].map(
    (label) => (screen.queryByLabelText(label) as HTMLInputElement | null)?.value,
  )
}

describe('SignUpPage', () => {
  it('should show the enabled social login buttons when sign up is open', async () => {
    vi.mocked(fetchSocialLoginOptions).mockResolvedValue({ providers: ['GOOGLE'], signupEnabled: true })
    renderSignUp()

    expect(await screen.findByRole('button', { name: 'Google로 로그인' })).not.toBeNull()
    expect(screen.queryByRole('button', { name: '카카오로 로그인' })).toBeNull()
  })

  it('should show 지금은 회원가입을 받지 않습니다 instead of the form when sign up is closed', async () => {
    vi.mocked(fetchSocialLoginOptions).mockResolvedValue({ providers: ['GOOGLE'], signupEnabled: false })
    renderSignUp()

    expect(await screen.findByText('지금은 회원가입을 받지 않습니다')).not.toBeNull()
    await waitFor(() => expect(screen.queryByLabelText('닉네임')).toBeNull())
    expect(screen.queryByRole('button', { name: '회원가입' })).toBeNull()
  })

  it('should show the form when the lookup fails', async () => {
    vi.mocked(fetchSocialLoginOptions).mockRejectedValue(new ApiError(503, null))
    renderSignUp()

    expect(await screen.findByLabelText('닉네임')).not.toBeNull()
    expect(screen.getByRole('button', { name: '회원가입' })).not.toBeNull()
  })

  it('should keep the typed values when the lookup failed and the window becomes visible again while the next lookup is still waiting', async () => {
    vi.mocked(fetchSocialLoginOptions).mockRejectedValue(new ApiError(503, null))
    renderSignUp()
    fireEvent.change(await screen.findByLabelText('이메일'), { target: { value: 'me@example.com' } })
    fireEvent.change(screen.getByLabelText('비밀번호'), { target: { value: 'abcd1234' } })
    fireEvent.change(screen.getByLabelText('닉네임'), { target: { value: '시청자1' } })
    vi.mocked(fetchSocialLoginOptions).mockClear()
    vi.mocked(fetchSocialLoginOptions).mockReturnValue(new Promise(() => {}))

    window.dispatchEvent(new Event('visibilitychange'))
    await waitFor(() => expect(fetchSocialLoginOptions).toHaveBeenCalledTimes(1))
    // 다시 조회하기 시작한 화면이 그려질 때까지 기다린다
    await act(() => new Promise((resolve) => setTimeout(resolve, 20)))

    expect(typedValues()).toEqual(['me@example.com', 'abcd1234', '시청자1'])
  })
})
