import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { addBannedWord, deleteBannedWord, fetchBannedWords, type BannedWord } from '../api/chatBannedWords.ts'
import { ApiError } from '../api/client.ts'
import BannedWords from './BannedWords.tsx'

vi.mock('../api/chatBannedWords.ts', () => ({
  fetchBannedWords: vi.fn(), addBannedWord: vi.fn(), deleteBannedWord: vi.fn(),
}))

const fetchWords = vi.mocked(fetchBannedWords)
const addWord = vi.mocked(addBannedWord)
const deleteWord = vi.mocked(deleteBannedWord)

beforeEach(() => {
  let saved: BannedWord[] = [{ id: 1, word: '나쁜말' }]
  fetchWords.mockReset().mockImplementation(async () => saved)
  addWord.mockReset().mockImplementation(async (word) => {
    const created = { id: 2, word }
    saved = [created, ...saved]
    return created
  })
  deleteWord.mockReset().mockImplementation(async (id) => {
    saved = saved.filter((item) => item.id !== id)
  })
})

afterEach(cleanup)

function page(client: QueryClient, memberId: number) {
  return (
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <BannedWords key={memberId} memberId={memberId} />
      </MemoryRouter>
    </QueryClientProvider>
  )
}

const rowText = () => screen.getByRole('group', { name: '채팅 금칙어 설정' }).textContent
const dialog = () => within(screen.getByRole('dialog', { name: '금칙어 관리' }))
const listed = () => dialog().getAllByRole('listitem', { name: /./ }).map((item) => item.getAttribute('aria-label'))

async function openWindow() {
  render(page(new QueryClient(), 12))
  await waitFor(() => expect(rowText()).toContain('등록된 금칙어 1개'))
  fireEvent.click(screen.getByRole('button', { name: '금칙어 관리' }))
  expect(listed()).toEqual(['나쁜말'])
}

function submit(word: string) {
  const input = dialog().getByRole('textbox', { name: '금칙어' })
  fireEvent.change(input, { target: { value: word } })
  fireEvent.click(dialog().getByRole('button', { name: '등록' }))
  return input
}

describe('BannedWords', () => {
  it('should update the list and the count when a word is added and deleted in the window', async () => {
    await openWindow()

    const input = submit('새말')
    await waitFor(() => expect(listed()).toEqual(['새말', '나쁜말']))
    expect(rowText()).toContain('등록된 금칙어 2개')
    expect(input).toHaveProperty('value', '')

    fireEvent.click(dialog().getByRole('button', { name: '나쁜말 삭제' }))
    await waitFor(() => expect(listed()).toEqual(['새말']))
    expect(rowText()).toContain('등록된 금칙어 1개')
  })

  it('should warn that a short word may block other words when the window opens', async () => {
    await openWindow()

    expect(dialog().getByText('짧은 단어는 다른 말까지 막을 수 있습니다.')).toBeTruthy()
  })

  it('should show the reason and keep the input when adding a word fails', async () => {
    await openWindow()
    addWord.mockRejectedValueOnce(new ApiError(409, { message: '이미 등록된 금칙어입니다' }))

    const input = submit('나쁜 말')

    expect((await dialog().findByRole('alert')).textContent).toBe('이미 등록된 금칙어입니다')
    expect(input).toHaveProperty('value', '나쁜 말')
    expect(listed()).toEqual(['나쁜말'])
  })

  it('should show the reason and keep the row when deleting a word fails', async () => {
    await openWindow()
    deleteWord.mockRejectedValueOnce(new ApiError(503, { message: '잠시 후 다시 시도해 주세요' }))

    fireEvent.click(dialog().getByRole('button', { name: '나쁜말 삭제' }))

    expect((await dialog().findByRole('alert')).textContent).toBe('잠시 후 다시 시도해 주세요')
    expect(listed()).toEqual(['나쁜말'])
    expect(rowText()).toContain('등록된 금칙어 1개')
  })

  it('should clear the reason and keep the input when the window is closed after adding a word fails', async () => {
    await openWindow()
    addWord.mockRejectedValueOnce(new ApiError(409, { message: '이미 등록된 금칙어입니다' }))
    submit('나쁜 말')
    await dialog().findByRole('alert')

    fireEvent.click(dialog().getByRole('button', { name: '닫기' }))
    await waitFor(() => expect(screen.queryByRole('alert')).toBeNull())

    fireEvent.click(screen.getByRole('button', { name: '금칙어 관리' }))
    expect(screen.queryByRole('alert')).toBeNull()
    expect(dialog().getByRole('textbox', { name: '금칙어' })).toHaveProperty('value', '나쁜 말')
  })

  it('should clear the reason when the input is edited after adding a word fails', async () => {
    await openWindow()
    addWord.mockRejectedValueOnce(new ApiError(409, { message: '이미 등록된 금칙어입니다' }))
    const input = submit('나쁜 말')
    await dialog().findByRole('alert')

    fireEvent.change(input, { target: { value: '나쁜 말투' } })

    await waitFor(() => expect(screen.queryByRole('alert')).toBeNull())
    expect(input).toHaveProperty('value', '나쁜 말투')
  })

  it('should clear the reason when the window is closed after deleting a word fails', async () => {
    await openWindow()
    deleteWord.mockRejectedValueOnce(new ApiError(503, { message: '잠시 후 다시 시도해 주세요' }))
    fireEvent.click(dialog().getByRole('button', { name: '나쁜말 삭제' }))
    await dialog().findByRole('alert')

    fireEvent.click(dialog().getByRole('button', { name: '닫기' }))

    await waitFor(() => expect(screen.queryByRole('alert')).toBeNull())
  })

  it('should keep word lists separate when another member signs in', async () => {
    const client = new QueryClient()
    const view = render(page(client, 12))
    await waitFor(() => expect(rowText()).toContain('등록된 금칙어 1개'))
    let finish!: (words: BannedWord[]) => void
    fetchWords.mockReturnValueOnce(new Promise((resolve) => { finish = resolve }))

    view.rerender(page(client, 13))
    await waitFor(() => expect(fetchWords).toHaveBeenCalledTimes(2))
    expect(rowText()).not.toContain('1개')

    await act(async () => finish([]))
    await waitFor(() => expect(rowText()).toContain('등록된 금칙어 0개'))
  })
})
