import { cleanup, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, describe, expect, it } from 'vitest'
import SocialLoginNotice from './SocialLoginNotice.tsx'

afterEach(cleanup)

describe('SocialLoginNotice', () => {
  it('should show the reason when the address has cancelled, expired, signup_closed or failed', () => {
    const messages = {
      cancelled: '소셜 로그인을 취소했습니다',
      expired: '이미 끝났거나 시간이 지난 요청입니다',
      signup_closed: '지금은 회원가입을 받지 않습니다',
      failed: '소셜 로그인에 실패했습니다. 다시 시도해 주세요',
    }
    for (const [reason, message] of Object.entries(messages)) {
      render(
        <MemoryRouter initialEntries={[`/login?social=${reason}`]}>
          <SocialLoginNotice />
        </MemoryRouter>,
      )
      expect(screen.getByRole('alert').textContent).toBe(message)
      cleanup()
    }
  })

  function renderAt(address: string) {
    render(
      <MemoryRouter initialEntries={[address]}>
        <SocialLoginNotice />
      </MemoryRouter>,
    )
  }

  it('should show 소셜 계정을 연결했습니다 as a status when the address has linked', () => {
    renderAt('/me/profile?social=linked')

    expect(screen.getByRole('status').textContent).toBe('소셜 계정을 연결했습니다')
  })

  it('should show 이미 다른 계정에 연결된 소셜 계정입니다 when the address has already_linked', () => {
    renderAt('/me/profile?social=already_linked')

    expect(screen.getByRole('alert').textContent).toBe('이미 다른 계정에 연결된 소셜 계정입니다')
  })
})
