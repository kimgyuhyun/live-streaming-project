import { type QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { fetchSocialLoginOptions } from '../api/auth.ts'
import { ApiError } from '../api/client.ts'
import { createQueryClient } from '../api/queryClient.ts'
import { fetchLinkedSocial, fetchMe, unlinkSocial, type MyInfoResponse } from '../api/members.ts'
import { fetchMyApplication } from '../api/streamerApplications.ts'
import MyPage from './MyPage.tsx'

vi.mock('../api/members.ts', () => ({
  fetchMe: vi.fn(),
  changeNickname: vi.fn(),
  changePassword: vi.fn(),
  fetchLinkedSocial: vi.fn(async () => ({ linked: [] })),
  startSocialLink: vi.fn(),
  unlinkSocial: vi.fn(),
}))
vi.mock('../api/auth.ts', () => ({
  fetchSocialLoginOptions: vi.fn(async () => ({ providers: [], signupEnabled: true })),
}))
vi.mock('../api/streamerApplications.ts', () => ({
  applyForStreamer: vi.fn(),
  fetchMyApplication: vi.fn(async () => ({ status: 'NONE' })),
}))

afterEach(cleanup)

function renderMyPage(email: string | null, address = '/me/profile') {
  const me = { id: 3, email, nickname: '시청자', role: 'MEMBER', profileImage: null }
  vi.mocked(fetchMe).mockResolvedValue(me as MyInfoResponse)
  const client = createQueryClient()
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[address]}>
        <MyPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return client
}

// 이미 받은 값이 있는 채로 다시 조회하고, 그 결과가 화면에 그려질 때까지 기다린다
async function refetch(client: QueryClient, queryKey: readonly unknown[]) {
  await act(async () => {
    await client.invalidateQueries({ queryKey, exact: true })
    await new Promise((resolve) => setTimeout(resolve, 0))
  })
}

// 이름표(dt) 바로 뒤의 값(dd)
async function valueOf(label: string) {
  return (await screen.findByText(label, { selector: 'dt' })).nextElementSibling?.textContent
}

describe('MyPage', () => {
  it('should show 없음 for email and hide the password form when the member has no email', async () => {
    renderMyPage(null)

    expect(await valueOf('이메일')).toBe('없음')
    expect(screen.getByRole('heading', { name: '닉네임 변경' })).not.toBeNull()
    expect(screen.queryByRole('heading', { name: '비밀번호 변경' })).toBeNull()
  })

  it('should show the email and the password form when the member has an email', async () => {
    renderMyPage('viewer@example.test')

    expect(await valueOf('이메일')).toBe('viewer@example.test')
    expect(screen.getByRole('heading', { name: '비밀번호 변경' })).not.toBeNull()
  })

  it('should show 이미 끝났거나 시간이 지난 요청입니다 when the address has expired', async () => {
    renderMyPage('viewer@example.test', '/me/profile?social=expired')

    expect((await screen.findByRole('alert')).textContent).toBe('이미 끝났거나 시간이 지난 요청입니다')
  })

  it('should show Google as 연결됨 when the member has linked Google', async () => {
    vi.mocked(fetchSocialLoginOptions).mockResolvedValueOnce({ providers: ['GOOGLE'], signupEnabled: true })
    vi.mocked(fetchLinkedSocial).mockResolvedValueOnce({ linked: ['GOOGLE'] })
    renderMyPage('viewer@example.test')

    const row = (await screen.findByText('Google')).closest('li') as HTMLElement
    expect(within(row).getByText('연결됨')).not.toBeNull()
  })

  it('should drop the linked notice when the member unlinks after linking', async () => {
    vi.mocked(fetchLinkedSocial).mockResolvedValueOnce({ linked: ['GOOGLE'] })
    vi.mocked(unlinkSocial).mockResolvedValue(undefined)
    renderMyPage('viewer@example.test', '/me/profile?social=linked')
    expect(await screen.findByText('소셜 계정을 연결했습니다')).not.toBeNull()

    fireEvent.click(await screen.findByRole('button', { name: 'Google 해제' }))
    const row = screen.getByText('Google').closest('li') as HTMLElement
    fireEvent.change(within(row).getByLabelText('현재 비밀번호'), { target: { value: 'abcd1234' } })
    fireEvent.click(within(row).getByRole('button', { name: '확인' }))

    expect(await screen.findByText('연결을 해제했습니다. 다른 기기에서는 로그아웃됩니다')).not.toBeNull()
    await waitFor(() => expect(screen.queryByText('소셜 계정을 연결했습니다')).toBeNull())
  })

  it('should show the reason when the member returns with already_linked', async () => {
    renderMyPage('viewer@example.test', '/me/profile?social=already_linked')

    expect((await screen.findByRole('alert')).textContent).toBe('이미 다른 계정에 연결된 소셜 계정입니다')
  })

  it('should keep the typed nickname when a member refetch fails', async () => {
    const client = renderMyPage('viewer@example.test')
    fireEvent.change(await screen.findByLabelText('새 닉네임'), { target: { value: '새이름' } })
    vi.mocked(fetchMe).mockRejectedValue(new TypeError('Failed to fetch'))

    await refetch(client, ['me'])

    expect((screen.queryByLabelText('새 닉네임') as HTMLInputElement | null)?.value).toBe('새이름')
  })

  it('should show 대기 when the member applies after a member refetch fails', async () => {
    const client = renderMyPage('viewer@example.test')
    await screen.findByRole('button', { name: '스트리머 신청' })
    vi.mocked(fetchMe).mockRejectedValue(new TypeError('Failed to fetch'))
    await refetch(client, ['me'])
    vi.mocked(fetchMyApplication).mockResolvedValueOnce({ status: 'PENDING' })

    fireEvent.click(screen.getByRole('button', { name: '스트리머 신청' }))

    expect(await screen.findByText('대기')).not.toBeNull()
  })

  it('should ask to log in when a member refetch answers 401', async () => {
    const client = renderMyPage('viewer@example.test')
    await screen.findByRole('heading', { name: '내 정보' })
    vi.mocked(fetchMe).mockRejectedValue(new ApiError(401, null))

    await refetch(client, ['me'])

    expect(screen.queryByRole('link', { name: '로그인' })).not.toBeNull()
    expect(screen.queryByRole('heading', { name: '내 정보' })).toBeNull()
  })
})
