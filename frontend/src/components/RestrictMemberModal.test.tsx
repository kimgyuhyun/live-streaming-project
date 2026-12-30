import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { restrictMember } from '../api/chatRestrictions.ts'
import { ApiError } from '../api/client.ts'
import RestrictMemberModal from './RestrictMemberModal.tsx'
vi.mock('../api/chatRestrictions.ts', () => ({ restrictMember: vi.fn() }))

const restrictMemberMock = vi.mocked(restrictMember)
const onClose = vi.fn()

function renderModal() {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <RestrictMemberModal memberId={31} nickname="철수" onClose={onClose} />
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  restrictMemberMock.mockReset()
  onClose.mockReset()
})

afterEach(cleanup)

describe('RestrictMemberModal', () => {
  it('should warn about irreversible replay chat and donation hiding, retained comments and new like restrictions when restricting a viewer', () => {
    renderModal()
    expect(screen.getByText('지난 다시보기의 채팅과 후원 알림은 가려지며 되돌릴 수 없습니다')).toBeTruthy()
    expect(screen.getByText('댓글 작성과 수정이 제한됩니다. 기존 댓글은 남습니다')).toBeTruthy()
    expect(screen.getByText('커뮤니티 게시글에 새로 좋아요를 누를 수 없습니다')).toBeTruthy()
  })

  it('should send the member id with the chosen duration and reason and close when confirmed', async () => {
    restrictMemberMock.mockResolvedValue({
      memberId: 31, nickname: '영희', reason: '도배', restrictedAt: '2026-12-24T00:00:00Z', expiresAt: null,
    })
    renderModal()
    expect(screen.getAllByRole('radio').map((radio) => radio.closest('label')?.textContent))
      .toEqual(['10분', '1일', '7일', '영구'])

    fireEvent.click(screen.getByRole('radio', { name: '7일' }))
    fireEvent.change(screen.getByRole('textbox', { name: '사유' }), { target: { value: '도배' } })
    fireEvent.click(screen.getByRole('button', { name: '제한' }))

    await waitFor(() => expect(onClose).toHaveBeenCalledTimes(1))
    expect(restrictMemberMock).toHaveBeenCalledTimes(1)
    expect(restrictMemberMock.mock.calls[0]![0]).toEqual({ memberId: 31, duration: 'SEVEN_DAYS', reason: '도배' })
  })

  it('should stay open with the server reason when restricting fails', async () => {
    restrictMemberMock.mockRejectedValue(new ApiError(503, {
      code: 'CHAT_CONTROL_UNAVAILABLE', message: '잠시 후 다시 시도해 주세요(서버)',
    }))
    renderModal()
    fireEvent.change(screen.getByRole('textbox', { name: '사유' }), { target: { value: '도배' } })

    fireEvent.click(screen.getByRole('button', { name: '제한' }))

    expect((await screen.findByRole('alert')).textContent).toBe('잠시 후 다시 시도해 주세요(서버)')
    expect(screen.getByRole('dialog', { name: '활동 제한' })).toBeTruthy()
    expect(screen.getByRole('textbox', { name: '사유' })).toHaveProperty('value', '도배')
    expect(onClose).not.toHaveBeenCalled()
  })
})
