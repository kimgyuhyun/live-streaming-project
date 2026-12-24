import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import LoginPage from './LoginPage.tsx'

vi.mock('../api/auth.ts', () => ({ login: vi.fn(async () => ({ id: 2 })) }))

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
})

// 사이드바의 목록처럼 로그인 화면에도 떠 있고, 응답이 오지 않는 조회
function SlowList() {
  useQuery({ queryKey: ['liveCategories'], queryFn: () => new Promise<never>(() => {}) })
  return null
}
