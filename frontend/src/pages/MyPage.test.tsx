import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { fetchMe, type MyInfoResponse } from '../api/members.ts'
import MyPage from './MyPage.tsx'

vi.mock('../api/members.ts', () => ({ fetchMe: vi.fn(), changeNickname: vi.fn(), changePassword: vi.fn() }))
vi.mock('../api/streamerApplications.ts', () => ({
  applyForStreamer: vi.fn(),
  fetchMyApplication: vi.fn(async () => ({ status: 'NONE' })),
}))

afterEach(cleanup)

function renderMyPage(email: string | null, address = '/me/profile') {
  const me = { id: 3, email, nickname: '시청자', role: 'MEMBER', profileImage: null }
  vi.mocked(fetchMe).mockResolvedValue(me as MyInfoResponse)
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={[address]}>
        <MyPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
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
})
