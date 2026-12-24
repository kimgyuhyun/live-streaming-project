import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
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
})
