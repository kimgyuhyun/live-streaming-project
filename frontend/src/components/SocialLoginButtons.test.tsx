import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchSocialLoginOptions, startSocialLogin } from '../api/auth.ts'
import { ApiError } from '../api/client.ts'
import SocialLoginButtons from './SocialLoginButtons.tsx'

vi.mock('../api/auth.ts', () => ({ fetchSocialLoginOptions: vi.fn(), startSocialLogin: vi.fn() }))

const assign = vi.fn()

beforeEach(() => {
  vi.stubGlobal('location', { assign })
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  vi.resetAllMocks()
})

function renderButtons() {
  const queryClient = new QueryClient()
  render(
    <QueryClientProvider client={queryClient}>
      <SocialLoginButtons />
    </QueryClientProvider>,
  )
  // 조회가 끝났는지 본다. 끝나기 전에도 버튼은 없다
  return () => queryClient.isFetching() === 0 && queryClient.getQueryCache().getAll().length === 1
}

describe('SocialLoginButtons', () => {
  it('should show only the Google button when only Google is enabled', async () => {
    vi.mocked(fetchSocialLoginOptions).mockResolvedValue({ providers: ['GOOGLE'], signupEnabled: true })

    renderButtons()

    expect(await screen.findByRole('button', { name: 'Google로 로그인' })).not.toBeNull()
    await waitFor(() => expect(screen.getAllByRole('button')).toHaveLength(1))
  })

  it('should move to the returned url when a button is clicked', async () => {
    vi.mocked(fetchSocialLoginOptions).mockResolvedValue({ providers: ['KAKAO'], signupEnabled: true })
    vi.mocked(startSocialLogin).mockResolvedValue({ url: 'https://company.example/authorize?state=1' })
    renderButtons()

    fireEvent.click(await screen.findByRole('button', { name: '카카오로 로그인' }))

    await waitFor(() => expect(assign).toHaveBeenCalledWith('https://company.example/authorize?state=1'))
    expect(vi.mocked(startSocialLogin).mock.calls[0][0]).toBe('KAKAO')
  })

  it('should render nothing when no provider is enabled', async () => {
    vi.mocked(fetchSocialLoginOptions).mockResolvedValue({ providers: [], signupEnabled: true })

    const settled = renderButtons()

    await waitFor(() => expect(settled()).toBe(true))
    expect(screen.queryByText('또는')).toBeNull()
    expect(screen.queryByRole('button')).toBeNull()
  })

  it('should render nothing when the lookup fails', async () => {
    vi.mocked(fetchSocialLoginOptions).mockRejectedValue(new ApiError(503, null))

    const settled = renderButtons()

    await waitFor(() => expect(settled()).toBe(true))
    expect(screen.queryByText('또는')).toBeNull()
    expect(screen.queryByRole('button')).toBeNull()
  })

  it('should show the error and stay clickable when the start fails', async () => {
    vi.mocked(fetchSocialLoginOptions).mockResolvedValue({ providers: ['NAVER'], signupEnabled: true })
    vi.mocked(startSocialLogin).mockRejectedValue(new ApiError(503, { message: '잠시 후 다시 시도해 주세요' }))
    renderButtons()

    fireEvent.click(await screen.findByRole('button', { name: '네이버로 로그인' }))

    expect((await screen.findByRole('alert')).textContent).toBe('잠시 후 다시 시도해 주세요')
    expect((screen.getByRole('button') as HTMLButtonElement).disabled).toBe(false)
    expect(assign).not.toHaveBeenCalled()
  })

  // 시작이 답했고 회사 화면으로 옮기는 중인 화면
  async function renderLeaving() {
    vi.mocked(fetchSocialLoginOptions).mockResolvedValue({ providers: ['KAKAO', 'GOOGLE'], signupEnabled: true })
    vi.mocked(startSocialLogin).mockResolvedValue({ url: 'https://company.example/authorize?state=1' })
    renderButtons()
    fireEvent.click(await screen.findByRole('button', { name: '카카오로 로그인' }))
    await waitFor(() => expect(assign).toHaveBeenCalledTimes(1))
    await act(() => new Promise((resolve) => setTimeout(resolve, 20)))
  }

  function blocked() {
    return screen.getAllByRole('button').map((button) => (button as HTMLButtonElement).disabled)
  }

  it('should not start again when a button is clicked after the start answered and the browser is still moving to the company page', async () => {
    await renderLeaving()

    fireEvent.click(screen.getByRole('button', { name: '카카오로 로그인' }))
    fireEvent.click(screen.getByRole('button', { name: 'Google로 로그인' }))
    await act(() => new Promise((resolve) => setTimeout(resolve, 20)))

    expect(startSocialLogin).toHaveBeenCalledTimes(1)
  })

  it('should unblock the buttons when the browser restores the page after going back', async () => {
    await renderLeaving()
    expect(blocked()).toEqual([true, true])

    window.dispatchEvent(Object.assign(new Event('pageshow'), { persisted: true }))

    await waitFor(() => expect(blocked()).toEqual([false, false]))
    fireEvent.click(screen.getByRole('button', { name: 'Google로 로그인' }))
    await waitFor(() => expect(startSocialLogin).toHaveBeenCalledTimes(2))
  })

  it('should unblock the buttons when the page is still open 10 seconds after the start answered with the timers moved forward and no pageshow event', async () => {
    // 실제 시간도 함께 흐르게 해 waitFor가 돈다
    vi.useFakeTimers({ shouldAdvanceTime: true })
    try {
      await renderLeaving()
      act(() => vi.advanceTimersByTime(9_000))
      expect(blocked()).toEqual([true, true])

      act(() => vi.advanceTimersByTime(1_000))

      await waitFor(() => expect(blocked()).toEqual([false, false]))
      fireEvent.click(screen.getByRole('button', { name: 'Google로 로그인' }))
      await waitFor(() => expect(startSocialLogin).toHaveBeenCalledTimes(2))
    } finally {
      vi.useRealTimers()
    }
  })
})
