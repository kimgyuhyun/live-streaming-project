import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client.ts'
import FollowButton from './FollowButton.tsx'

const { status, enable, disable } = vi.hoisted(() => ({
  status: vi.fn(), enable: vi.fn(), disable: vi.fn(),
}))
vi.mock('../api/follows.ts', () => ({
  fetchFollowStatus: status, enableNotifications: enable, disableNotifications: disable,
  follow: vi.fn(), unfollow: vi.fn(),
}))

beforeEach(() => {
  vi.resetAllMocks()
  status.mockResolvedValue({ following: true, notifying: true })
  enable.mockResolvedValue(undefined)
  disable.mockResolvedValue(undefined)
})
afterEach(cleanup)

async function bell(client = new QueryClient()) {
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter><FollowButton channelId={7} channelName="하늘" /></MemoryRouter>
    </QueryClientProvider>,
  )
  return screen.findByRole('button', { name: '방송 시작 알림' })
}

describe('FollowButton', () => {
  it('should keep the bell muted when a deferred status refetch started with cached notifications enabled resolves with the old value after disabling succeeds', async () => {
    const client = new QueryClient()
    const enabled = { following: true, notifying: true }
    client.setQueryData(['follow', 7], enabled)
    let finish!: (value: typeof enabled) => void
    status.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    const button = await bell(client)
    expect(status).toHaveBeenCalledWith(7)
    expect(client.isFetching()).toBe(1)
    expect(button.getAttribute('aria-pressed')).toBe('true')
    fireEvent.click(button)
    await waitFor(() => expect(button.getAttribute('aria-pressed')).toBe('false'))
    expect(disable).toHaveBeenCalledWith(7)
    await act(async () => finish(enabled))
    await waitFor(() => expect(client.isFetching()).toBe(0))
    expect(client.getQueryData(['follow', 7])).toEqual({ following: true, notifying: false })
    expect(button.getAttribute('aria-pressed')).toBe('false')
  })

  it('should toggle the pressed state icon and tooltip both ways when the member changes 방송 시작 알림', async () => {
    const button = await bell()
    const icon = button.querySelector('svg')?.innerHTML
    expect(button.getAttribute('aria-pressed')).toBe('true')
    expect(button.getAttribute('data-tooltip')).toBe('알림 끄기')
    fireEvent.click(button)
    await waitFor(() => expect(button.getAttribute('aria-pressed')).toBe('false'))
    expect(disable).toHaveBeenCalledWith(7)
    expect(button.getAttribute('data-tooltip')).toBe('알림 켜기')
    expect(button.querySelector('svg')?.innerHTML).not.toBe(icon)
    fireEvent.click(button)
    await waitFor(() => expect(button.getAttribute('aria-pressed')).toBe('true'))
    expect(enable).toHaveBeenCalledWith(7)
    expect(button.querySelector('svg')?.innerHTML).toBe(icon)
  })

  it('should restore the old state and show 알림 설정을 바꾸지 못했습니다 when saving fails', async () => {
    disable.mockRejectedValue(new Error())
    const button = await bell()
    fireEvent.click(button)
    await screen.findByText('알림 설정을 바꾸지 못했습니다')
    expect(button.getAttribute('aria-pressed')).toBe('true')
    expect(button.getAttribute('data-tooltip')).toBe('알림 끄기')
  })

  it('should refresh follow status when saving returns 409', async () => {
    disable.mockRejectedValue(new ApiError(409, { code: 'NOT_FOLLOWING' }))
    const button = await bell()
    status.mockResolvedValue({ following: false, notifying: false })
    fireEvent.click(button)
    await screen.findByRole('button', { name: '팔로우' })
    expect(status).toHaveBeenCalledTimes(2)
    expect(screen.queryByRole('button', { name: '방송 시작 알림' })).toBeNull()
  })
})
