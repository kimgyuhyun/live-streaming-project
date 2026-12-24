import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/client.ts'
import { fetchFollowStatus } from '../api/follows.ts'
import DonateButton from './DonateButton.tsx'

vi.mock('../api/follows.ts', () => ({ fetchFollowStatus: vi.fn(), follow: vi.fn(), unfollow: vi.fn() }))
// 팝업 안쪽은 DonationModal.test.tsx가 본다. 여기서는 열렸는지만 본다
vi.mock('./DonationModal.tsx', () => ({
  default: ({ channelId }: { channelId: number }) => <div role="dialog" aria-label={`후원 팝업 ${channelId}`} />,
}))

const fetchFollowStatusMock = vi.mocked(fetchFollowStatus)

afterEach(() => {
  cleanup()
  vi.resetAllMocks()
})

type Viewer = 'member' | 'loggedOut' | 'own'

function renderButton(viewer: Viewer, live: boolean) {
  if (viewer === 'member') fetchFollowStatusMock.mockResolvedValue({ following: false, notifying: false })
  if (viewer === 'loggedOut') fetchFollowStatusMock.mockRejectedValue(new ApiError(401, { code: 'UNAUTHENTICATED' }))
  if (viewer === 'own') {
    fetchFollowStatusMock.mockRejectedValue(new ApiError(400, { code: 'CANNOT_FOLLOW_OWN_CHANNEL' }))
  }
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MemoryRouter initialEntries={['/channels/7']}>
        <Routes>
          <Route
            path="/channels/7"
            element={
              <DonateButton channelId={7} live={live}>
                후원하기
              </DonateButton>
            }
          />
          <Route path="/login" element={<p>로그인 화면</p>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

describe('DonateButton', () => {
  it('should open the donation popup when a member clicks it on a live channel', async () => {
    renderButton('member', true)

    fireEvent.click(await screen.findByRole('button', { name: '후원하기' }))

    expect(screen.getByRole('dialog', { name: '후원 팝업 7' })).not.toBeNull()
  })

  it('should go to the login page when a logged-out visitor clicks it on a live channel', async () => {
    renderButton('loggedOut', true)

    fireEvent.click(await screen.findByRole('button', { name: '후원하기' }))

    expect(screen.getByText('로그인 화면')).not.toBeNull()
  })

  it('should not render when the viewer owns the channel', async () => {
    renderButton('own', true)

    await waitFor(() => expect(fetchFollowStatusMock).toHaveBeenCalled())
    await new Promise((resolve) => setTimeout(resolve, 0))
    expect(screen.queryByRole('button', { name: '후원하기' })).toBeNull()
  })

  it('should be disabled when the channel is offline', async () => {
    renderButton('member', false)

    const button = (await screen.findByRole('button', { name: '후원하기' })) as HTMLButtonElement

    expect(button.disabled).toBe(true)
  })
})
