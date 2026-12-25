import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { fetchSocialLoginOptions } from '../api/auth.ts'
import { ApiError } from '../api/client.ts'
import LoginPage from './LoginPage.tsx'

vi.mock('../api/auth.ts', () => ({
  login: vi.fn(async () => ({ id: 2 })),
  fetchSocialLoginOptions: vi.fn(async () => ({ providers: ['GOOGLE'], signupEnabled: true })),
}))

afterEach(cleanup)

describe('LoginPage', () => {
  it('should drop every cached value of the previous member when a member logs in', async () => {
    const queryClient = new QueryClient()
    queryClient.setQueryData(['points'], { balance: 5000 })
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/login']}>
          <Routes>
            <Route path="/" element={<p>메인 화면</p>} />
            <Route path="/login" element={<LoginPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )
    fireEvent.change(screen.getByLabelText('이메일'), { target: { value: 'b@example.test' } })
    fireEvent.change(screen.getByLabelText('비밀번호'), { target: { value: 'password' } })

    fireEvent.click(screen.getByRole('button', { name: '로그인' }))

    await screen.findByText('메인 화면')
    expect(queryClient.getQueryData(['points'])).toBeUndefined()
  })

  it('should leave the login page without waiting for lists that are still loading', async () => {
    const queryClient = new QueryClient()
    render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={['/login']}>
          <SlowList />
          <Routes>
            <Route path="/" element={<p>메인 화면</p>} />
            <Route path="/login" element={<LoginPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )
    fireEvent.change(screen.getByLabelText('이메일'), { target: { value: 'b@example.test' } })
    fireEvent.change(screen.getByLabelText('비밀번호'), { target: { value: 'password' } })

    fireEvent.click(screen.getByRole('button', { name: '로그인' }))

    expect(await screen.findByText('메인 화면')).not.toBeNull()
  })

  it('should show the enabled social login buttons when the page opens', async () => {
    renderLogin('/login')

    expect(await screen.findByRole('button', { name: 'Google로 로그인' })).not.toBeNull()
    await waitFor(() => expect(screen.queryByRole('button', { name: '카카오로 로그인' })).toBeNull())
  })

  it('should show the reason and the social login buttons when a social login failed', async () => {
    renderLogin('/login?social=failed')

    expect((await screen.findByRole('alert')).textContent).toBe('소셜 로그인에 실패했습니다. 다시 시도해 주세요')
    expect(await screen.findByRole('button', { name: 'Google로 로그인' })).not.toBeNull()
  })

  it('should hide the sign up link when sign up is closed', async () => {
    vi.mocked(fetchSocialLoginOptions).mockResolvedValueOnce({ providers: ['GOOGLE'], signupEnabled: false })
    const settled = renderLogin('/login')

    await waitFor(() => expect(settled()).toBe(true))
    expect(await screen.findByRole('button', { name: 'Google로 로그인' })).not.toBeNull()
    expect(screen.queryByRole('link', { name: /회원가입/ })).toBeNull()
  })

  it('should show the sign up link when the lookup fails', async () => {
    vi.mocked(fetchSocialLoginOptions).mockRejectedValueOnce(new ApiError(503, null))
    renderLogin('/login')

    expect((await screen.findByRole('link', { name: /회원가입/ })).getAttribute('href')).toBe('/signup')
  })
})

function renderLogin(address: string) {
  const queryClient = new QueryClient()
  render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[address]}>
        <LoginPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return () => queryClient.isFetching() === 0 && queryClient.getQueryCache().getAll().length === 1
}

// 사이드바의 목록처럼 로그인 화면에도 떠 있고, 응답이 오지 않는 조회
function SlowList() {
  useQuery({ queryKey: ['liveCategories'], queryFn: () => new Promise<never>(() => {}) })
  return null
}
