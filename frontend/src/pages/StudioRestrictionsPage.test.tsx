import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter, Outlet, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  fetchChatRestrictions, releaseMember, restrictMember, type ChatRestrictionItem,
} from '../api/chatRestrictions.ts'
import { ApiError } from '../api/client.ts'
import type { MyInfoResponse } from '../api/members.ts'
import StudioRestrictionsPage from './StudioRestrictionsPage.tsx'
vi.mock('../api/chatRestrictions.ts', () => ({
  fetchChatRestrictions: vi.fn(), restrictMember: vi.fn(), releaseMember: vi.fn(),
}))

const fetchMock = vi.mocked(fetchChatRestrictions)
const restrictMock = vi.mocked(restrictMember)
const releaseMock = vi.mocked(releaseMember)
const STREAMER: MyInfoResponse = { id: 17, email: 'streamer@example.test', nickname: '스트리머', role: 'STREAMER', profileImage: null }

// 서버가 들고 있는 목록. 최근에 막은 순이다
let saved: ChatRestrictionItem[] = []

function restriction(memberId: number, nickname: string, item: Partial<ChatRestrictionItem> = {}): ChatRestrictionItem {
  return {
    memberId,
    nickname,
    reason: null,
    restrictedAt: new Date(2026, 11, 17, 9, 5).toISOString(),
    expiresAt: new Date(2026, 11, 24, 18, 40).toISOString(),
    ...item,
  }
}

function renderPage() {
  return render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter>
        <Routes>
          <Route element={<Outlet context={STREAMER} />}>
            <Route index element={<StudioRestrictionsPage />} />
          </Route>
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

function nicknames() {
  return within(screen.getByRole('table', { name: '활동 제한 목록' })).getAllByRole('row').slice(1)
    .map((row) => within(row).getAllByRole('cell')[0]!.textContent)
}

function fillForm(nickname: string, reason: string) {
  fireEvent.change(screen.getByLabelText('활동 제한 추가'), { target: { value: nickname } })
  fireEvent.change(screen.getByLabelText('제한 기간'), { target: { value: 'SEVEN_DAYS' } })
  fireEvent.change(screen.getByLabelText('사유'), { target: { value: reason } })
}

beforeEach(() => {
  saved = []
  fetchMock.mockReset().mockImplementation(async (offset, nickname) => {
    const matching = saved.filter((item) => item.nickname.includes(nickname))
    return { items: matching.slice(offset, offset + 20), hasMore: matching.length > offset + 20 }
  })
  restrictMock.mockReset().mockImplementation(async (request) => {
    const item = restriction(99, 'nickname' in request ? request.nickname : '', { reason: request.reason })
    saved = [item, ...saved]
    return item
  })
  releaseMock.mockReset().mockImplementation(async (memberId) => {
    saved = saved.filter((item) => item.memberId !== memberId)
  })
})

afterEach(cleanup)

describe('StudioRestrictionsPage', () => {
  it('should warn about irreversible replay chat and donation hiding, retained comments and new like restrictions when restricting a viewer in studio', () => {
    renderPage()
    expect(screen.getByText('지난 다시보기의 채팅과 후원 알림은 가려지며 되돌릴 수 없습니다')).toBeTruthy()
    expect(screen.getByText('댓글 작성과 수정이 제한됩니다. 기존 댓글은 남습니다')).toBeTruthy()
    expect(screen.getByText('커뮤니티 게시글에 새로 좋아요를 누를 수 없습니다')).toBeTruthy()
  })

  it('should show the empty text when nobody is restricted', async () => {
    renderPage()

    expect(await screen.findByText('등록된 사용자가 없습니다.')).not.toBeNull()
    expect(screen.queryByRole('tab')).toBeNull()
    expect(fetchMock).toHaveBeenCalledTimes(1)
  })

  it('should offer no release requests, registrar column or total count when the page opens', async () => {
    saved = [restriction(31, '철수')]
    renderPage()
    await screen.findByText('철수')

    expect(screen.queryByText(/해제 요청/)).toBeNull()
    expect(screen.getAllByRole('columnheader').map((header) => header.textContent))
      .toEqual(['활동 제한', '등록일', '제한기간', '제한사유', '액션'])
    expect(screen.getByRole('heading', { name: /활동 제한 목록/ }).textContent).toBe('활동 제한 목록')
  })

  it('should keep 추가 disabled until a nickname is typed', () => {
    renderPage()
    const add = screen.getByRole('button', { name: '추가' }) as HTMLButtonElement
    expect(add.disabled).toBe(true)

    fireEvent.change(screen.getByLabelText('활동 제한 추가'), { target: { value: '시청자' } })

    expect(add.disabled).toBe(false)
  })

  it('should show nickname, date, period and reason of each restriction when the page opens', async () => {
    saved = [restriction(31, '철수', { reason: '도배' }), restriction(32, '민수')]
    renderPage()

    const row = (await screen.findByText('철수')).closest('tr')!
    expect(within(row).getAllByRole('cell').slice(0, 4).map((cell) => cell.textContent))
      .toEqual(['철수', '2026.12.17', '2026.12.24 18:40까지', '도배'])
    expect(nicknames()).toEqual(['철수', '민수'])
  })

  it('should show 영구 when the restriction has no end', async () => {
    saved = [restriction(31, '철수', { expiresAt: null })]
    renderPage()

    const row = (await screen.findByText('철수')).closest('tr')!
    expect(within(row).getAllByRole('cell')[2]!.textContent).toBe('영구')
  })

  it('should append the next restrictions when 더 보기 is clicked', async () => {
    saved = Array.from({ length: 21 }, (_, i) => restriction(100 + i, `회원${i}`))
    renderPage()
    await screen.findByText('회원0')
    expect(nicknames()).toHaveLength(20)

    fireEvent.click(screen.getByRole('button', { name: '더 보기' }))

    await screen.findByText('회원20')
    expect(nicknames()).toEqual(saved.map((item) => item.nickname))
    expect(screen.queryByRole('button', { name: '더 보기' })).toBeNull()
  })

  it('should request the filtered list when a nickname is searched', async () => {
    saved = [restriction(31, '철수'), restriction(32, '민수')]
    renderPage()
    await screen.findByText('철수')

    fireEvent.change(screen.getByLabelText('활동 제한 닉네임'), { target: { value: ' 민 ' } })
    fireEvent.click(screen.getByRole('button', { name: '검색' }))

    await waitFor(() => expect(nicknames()).toEqual(['민수']))
    expect(fetchMock.mock.lastCall!.slice(0, 2)).toEqual([0, '민'])
  })

  it('should send nickname, duration and reason and show the new row first when 추가 is clicked', async () => {
    saved = [restriction(31, '철수')]
    renderPage()
    await screen.findByText('철수')

    fillForm('민수', '도배')
    fireEvent.click(screen.getByRole('button', { name: '추가' }))

    await waitFor(() => expect(nicknames()).toEqual(['민수', '철수']))
    expect(restrictMock.mock.calls.map(([request]) => request))
      .toEqual([{ nickname: '민수', duration: 'SEVEN_DAYS', reason: '도배' }])
    expect(screen.getByLabelText('활동 제한 추가')).toHaveProperty('value', '')
    expect(screen.getByLabelText('사유')).toHaveProperty('value', '')
  })

  it('should clear the search and show the new row first when 추가 succeeds during a search', async () => {
    saved = [restriction(31, '철수'), restriction(32, '영희')]
    renderPage()
    await screen.findByText('철수')
    fireEvent.change(screen.getByLabelText('활동 제한 닉네임'), { target: { value: '영희' } })
    fireEvent.click(screen.getByRole('button', { name: '검색' }))
    await waitFor(() => expect(nicknames()).toEqual(['영희']))

    fillForm('민수', '도배')
    fireEvent.click(screen.getByRole('button', { name: '추가' }))

    await waitFor(() => expect(nicknames()).toEqual(['민수', '철수', '영희']))
    expect(screen.getByLabelText('활동 제한 닉네임')).toHaveProperty('value', '')
  })

  it('should remove the row when 해제 is clicked', async () => {
    saved = [restriction(31, '철수'), restriction(32, '민수')]
    renderPage()
    const row = (await screen.findByText('철수')).closest('tr')!

    fireEvent.click(within(row).getByRole('button', { name: '해제' }))

    await waitFor(() => expect(nicknames()).toEqual(['민수']))
    expect(releaseMock.mock.calls.map(([memberId]) => memberId)).toEqual([31])
  })

  it('should show the server reason and keep the inputs when adding fails', async () => {
    restrictMock.mockRejectedValue(new ApiError(404, { code: 'MEMBER_NOT_FOUND', message: '회원을 찾을 수 없습니다' }))
    renderPage()
    await screen.findByText('등록된 사용자가 없습니다.')

    fillForm('없는회원', '도배')
    fireEvent.click(screen.getByRole('button', { name: '추가' }))

    expect((await screen.findByRole('alert')).textContent).toBe('회원을 찾을 수 없습니다')
    expect(['활동 제한 추가', '제한 기간', '사유'].map((label) =>
      (screen.getByLabelText(label) as HTMLInputElement | HTMLSelectElement).value))
      .toEqual(['없는회원', 'SEVEN_DAYS', '도배'])
  })

  it('should show the server reason and keep the row when releasing fails', async () => {
    releaseMock.mockRejectedValue(new ApiError(503, {
      code: 'CHAT_CONTROL_UNAVAILABLE', message: '잠시 후 다시 시도해 주세요(서버)',
    }))
    saved = [restriction(31, '철수')]
    renderPage()
    const row = (await screen.findByText('철수')).closest('tr')!

    fireEvent.click(within(row).getByRole('button', { name: '해제' }))

    expect((await screen.findByRole('alert')).textContent).toBe('잠시 후 다시 시도해 주세요(서버)')
    expect(nicknames()).toEqual(['철수'])
  })

  function failNextRefresh() {
    fetchMock.mockRejectedValue(new ApiError(503, { code: 'UNAVAILABLE', message: '목록을 읽지 못했습니다(서버)' }))
  }

  // 화면의 안내가 하나뿐이고 목록 카드 안에 있다. 추가·해제의 실패 안내는 없다
  async function expectOnlyListError() {
    const alert = await screen.findByRole('alert')
    expect(alert.textContent).toBe('목록을 읽지 못했습니다(서버)')
    expect(within(screen.getByRole('region', { name: '활동 제한 목록' })).getByRole('alert')).toBe(alert)
  }

  it('should clear the inputs and show the list error with the old rows when 추가 succeeds but the refresh fails', async () => {
    saved = [restriction(31, '철수')]
    renderPage()
    await screen.findByText('철수')
    failNextRefresh()

    fillForm('민수', '도배')
    fireEvent.click(screen.getByRole('button', { name: '추가' }))

    await expectOnlyListError()
    expect(restrictMock).toHaveBeenCalledTimes(1)
    expect(screen.getByLabelText('활동 제한 추가')).toHaveProperty('value', '')
    expect(screen.getByLabelText('사유')).toHaveProperty('value', '')
    expect(nicknames()).toEqual(['철수'])
  })

  it('should show the list error with the old rows when 해제 succeeds but the refresh fails', async () => {
    saved = [restriction(31, '철수')]
    renderPage()
    const row = (await screen.findByText('철수')).closest('tr')!
    failNextRefresh()

    fireEvent.click(within(row).getByRole('button', { name: '해제' }))

    await expectOnlyListError()
    expect(releaseMock).toHaveBeenCalledTimes(1)
    expect(nicknames()).toEqual(['철수'])
  })
})
