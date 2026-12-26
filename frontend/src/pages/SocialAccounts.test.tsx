import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchSocialLoginOptions, type SocialProvider } from '../api/auth.ts'
import { ApiError } from '../api/client.ts'
import { fetchLinkedSocial, startSocialLink, unlinkSocial } from '../api/members.ts'
import SocialAccounts from './SocialAccounts.tsx'

vi.mock('../api/auth.ts', () => ({ fetchSocialLoginOptions: vi.fn() }))
vi.mock('../api/members.ts', () => ({ fetchLinkedSocial: vi.fn(), startSocialLink: vi.fn(), unlinkSocial: vi.fn() }))

const COMPANY_URL = 'https://company.example/authorize?state=1'
const assign = vi.fn()

beforeEach(() => {
  vi.stubGlobal('location', { assign })
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  vi.resetAllMocks()
})

function givenProviders(enabled: SocialProvider[], linked: SocialProvider[]) {
  vi.mocked(fetchSocialLoginOptions).mockResolvedValue({ providers: enabled, signupEnabled: true })
  vi.mocked(fetchLinkedSocial).mockResolvedValue({ linked })
}

function renderAccounts(hasPassword: boolean) {
  const queryClient = new QueryClient()
  render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter>
        <SocialAccounts memberId={3} hasPassword={hasPassword} />
      </MemoryRouter>
    </QueryClientProvider>,
  )
  // 두 조회가 모두 끝났는지 본다
  return () => queryClient.isFetching() === 0 && queryClient.getQueryCache().getAll().length === 2
}

async function rowOf(name: string) {
  return within((await screen.findByText(name)).closest('li') as HTMLElement)
}

async function submitPassword(name: string, button: string, password: string) {
  fireEvent.click(await screen.findByRole('button', { name: button }))
  const row = await rowOf(name)
  fireEvent.change(row.getByLabelText('현재 비밀번호'), { target: { value: password } })
  fireEvent.click(row.getByRole('button', { name: '확인' }))
}

describe('SocialAccounts', () => {
  it('should list enabled or linked providers and hide a provider that is disabled and not linked when both lookups finish', async () => {
    givenProviders(['GOOGLE'], ['KAKAO'])

    const settled = renderAccounts(true)

    await waitFor(() => expect(settled()).toBe(true))
    expect((await rowOf('Google')).getByText('연결 안 됨')).not.toBeNull()
    expect((await rowOf('카카오')).getByText('연결됨')).not.toBeNull()
    expect(screen.getAllByRole('button').map((button) => button.getAttribute('aria-label')).sort()).toEqual([
      'Google 연결',
      '카카오 해제',
    ])
    expect(screen.queryByText('네이버')).toBeNull()
  })

  it('should send the typed password and move to the returned url when a member with a password links a provider', async () => {
    givenProviders(['GOOGLE'], [])
    vi.mocked(startSocialLink).mockResolvedValue({ url: COMPANY_URL })
    renderAccounts(true)

    await submitPassword('Google', 'Google 연결', 'abcd1234')

    await waitFor(() => expect(assign).toHaveBeenCalledWith(COMPANY_URL))
    expect(vi.mocked(startSocialLink).mock.calls).toEqual([['GOOGLE', 'abcd1234']])
  })

  it('should start without asking a password when a member without a password links a provider', async () => {
    givenProviders(['GOOGLE', 'KAKAO'], ['GOOGLE'])
    vi.mocked(startSocialLink).mockResolvedValue({ url: COMPANY_URL })
    renderAccounts(false)

    fireEvent.click(await screen.findByRole('button', { name: '카카오 연결' }))

    await waitFor(() => expect(assign).toHaveBeenCalledWith(COMPANY_URL))
    expect(vi.mocked(startSocialLink).mock.calls).toEqual([['KAKAO', undefined]])
    expect(screen.queryByLabelText('현재 비밀번호')).toBeNull()
  })

  it('should show the provider as not linked and tell that other devices are logged out when unlinking succeeds', async () => {
    givenProviders(['GOOGLE'], ['GOOGLE'])
    vi.mocked(unlinkSocial).mockImplementation(async () => {
      vi.mocked(fetchLinkedSocial).mockResolvedValue({ linked: [] })
    })
    renderAccounts(true)

    await submitPassword('Google', 'Google 해제', 'abcd1234')

    expect(await screen.findByText('연결을 해제했습니다. 다른 기기에서는 로그아웃됩니다')).not.toBeNull()
    expect((await rowOf('Google')).getByText('연결 안 됨')).not.toBeNull()
    expect(vi.mocked(unlinkSocial).mock.calls).toEqual([['GOOGLE', 'abcd1234']])
    expect(screen.queryByLabelText('현재 비밀번호')).toBeNull()
  })

  it('should render nothing when no provider is enabled or linked', async () => {
    givenProviders([], [])

    const settled = renderAccounts(true)

    await waitFor(() => expect(settled()).toBe(true))
    expect(screen.queryByRole('heading')).toBeNull()
    expect(screen.queryByRole('button')).toBeNull()
  })

  it('should block the buttons when the start answered and the browser is still moving to the company page', async () => {
    givenProviders(['GOOGLE', 'KAKAO', 'NAVER'], ['GOOGLE'])
    vi.mocked(startSocialLink).mockResolvedValue({ url: COMPANY_URL })
    renderAccounts(false)
    fireEvent.click(await screen.findByRole('button', { name: '카카오 연결' }))
    await waitFor(() => expect(assign).toHaveBeenCalledTimes(1))

    fireEvent.click(screen.getByRole('button', { name: '네이버 연결' }))

    expect(screen.getAllByRole('button').map((button) => (button as HTMLButtonElement).disabled)).toEqual([
      true,
      true,
      true,
    ])
    expect(startSocialLink).toHaveBeenCalledTimes(1)
  })

  it('should show the server message and keep the password field when the password is wrong', async () => {
    givenProviders(['GOOGLE'], [])
    vi.mocked(startSocialLink).mockRejectedValue(new ApiError(400, { message: '현재 비밀번호가 맞지 않습니다' }))
    renderAccounts(true)

    await submitPassword('Google', 'Google 연결', 'wrong1234')

    expect((await screen.findByRole('alert')).textContent).toBe('현재 비밀번호가 맞지 않습니다')
    expect((await rowOf('Google')).getByLabelText('현재 비밀번호')).not.toBeNull()
    expect(assign).not.toHaveBeenCalled()
  })

  it('should show 다시 로그인한 뒤 바꿀 수 있습니다 when the login is too old', async () => {
    givenProviders(['GOOGLE', 'KAKAO'], ['GOOGLE'])
    vi.mocked(startSocialLink).mockRejectedValue(new ApiError(403, { message: '다시 로그인한 뒤 바꿀 수 있습니다' }))
    renderAccounts(false)

    fireEvent.click(await screen.findByRole('button', { name: '카카오 연결' }))

    expect((await screen.findByRole('alert')).textContent).toBe('다시 로그인한 뒤 바꿀 수 있습니다')
  })

  it('should still show a linked provider with its unlink button when the enabled provider lookup fails', async () => {
    givenProviders([], ['GOOGLE'])
    vi.mocked(fetchSocialLoginOptions).mockRejectedValue(new ApiError(503, null))

    renderAccounts(true)

    expect(await screen.findByRole('button', { name: 'Google 해제' })).not.toBeNull()
  })

  it('should show the error when the linked provider lookup fails', async () => {
    givenProviders(['GOOGLE'], [])
    vi.mocked(fetchLinkedSocial).mockRejectedValue(new ApiError(503, { message: '잠시 후 다시 시도해 주세요' }))

    renderAccounts(true)

    expect((await screen.findByRole('alert')).textContent).toBe('잠시 후 다시 시도해 주세요')
    expect(screen.queryByRole('button')).toBeNull()
  })

  it('should not unlink the provider when the list is refetched as linked after the password field for linking was opened', async () => {
    givenProviders(['GOOGLE'], [])
    vi.mocked(startSocialLink).mockRejectedValue(new ApiError(409, { message: '이미 연결한 소셜 로그인입니다' }))
    renderAccounts(true)
    fireEvent.click(await screen.findByRole('button', { name: 'Google 연결' }))
    vi.mocked(fetchLinkedSocial).mockResolvedValue({ linked: ['GOOGLE'] })
    // 다른 탭에서 연결하고 이 탭으로 돌아오면 목록을 다시 조회한다
    window.dispatchEvent(new Event('visibilitychange'))
    await screen.findByRole('button', { name: 'Google 해제' })

    const row = await rowOf('Google')
    fireEvent.change(row.getByLabelText('현재 비밀번호'), { target: { value: 'abcd1234' } })
    fireEvent.click(row.getByRole('button', { name: '확인' }))

    await waitFor(() => expect(vi.mocked(startSocialLink).mock.calls).toEqual([['GOOGLE', 'abcd1234']]))
    expect((await screen.findByRole('alert')).textContent).toBe('이미 연결한 소셜 로그인입니다')
    expect(unlinkSocial).not.toHaveBeenCalled()
  })

  it('should show the provider as linked when starting to link fails because it was already linked elsewhere', async () => {
    givenProviders(['GOOGLE'], [])
    vi.mocked(startSocialLink).mockImplementation(async () => {
      vi.mocked(fetchLinkedSocial).mockResolvedValue({ linked: ['GOOGLE'] })
      throw new ApiError(409, { message: '이미 연결한 소셜 로그인입니다' })
    })
    renderAccounts(true)

    await submitPassword('Google', 'Google 연결', 'abcd1234')

    expect(await screen.findByText('연결됨')).not.toBeNull()
    expect(screen.queryByText('연결 안 됨')).toBeNull()
    expect(screen.getByRole('alert').textContent).toBe('이미 연결한 소셜 로그인입니다')
  })
})
