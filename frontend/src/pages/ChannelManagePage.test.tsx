import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fetchMyChannel, updateChannel, updateLinks, type ChannelResponse } from '../api/channels.ts'
import { ApiError } from '../api/client.ts'
import ChannelManagePage from './ChannelManagePage.tsx'

vi.mock('../api/channels.ts', () => ({ fetchMyChannel: vi.fn(), updateChannel: vi.fn(), updateLinks: vi.fn() }))

const fetchMyChannelMock = vi.mocked(fetchMyChannel)
const updateChannelMock = vi.mocked(updateChannel)
const updateLinksMock = vi.mocked(updateLinks)

const FIRST_LINK = 'https://youtube.com/@a'
const SECOND_LINK = 'https://instagram.com/a'

const CHANNEL: ChannelResponse = {
  id: 7,
  name: '하늘',
  description: '안녕하세요',
  live: false,
  title: '하늘의 방송',
  demo: false,
  followerCount: 0,
  viewerCount: 0,
  category: null,
  tags: [],
  links: [],
}

function renderPage() {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <ChannelManagePage />
    </QueryClientProvider>,
  )
}

// 위·아래에 같은 버튼이 있다. 위쪽 것을 누른다
function button(name: string) {
  return screen.getAllByRole('button', { name })[0] as HTMLButtonElement
}

beforeEach(() => {
  fetchMyChannelMock.mockReset().mockResolvedValue(CHANNEL)
  updateChannelMock.mockReset().mockResolvedValue({ ...CHANNEL, name: '새 이름' })
  updateLinksMock.mockReset().mockResolvedValue(CHANNEL)
})

afterEach(cleanup)

describe('ChannelManagePage', () => {
  it('should keep 저장 disabled until something changes', async () => {
    renderPage()
    await screen.findByLabelText('채널 이름')

    expect(button('저장').disabled).toBe(true)
  })

  it('should save the channel name and description', async () => {
    renderPage()

    fireEvent.change(await screen.findByLabelText('채널 이름'), { target: { value: '새 이름' } })
    fireEvent.click(button('저장'))

    expect(await screen.findByText('저장했습니다')).not.toBeNull()
    expect(updateChannelMock).toHaveBeenCalledWith(7, { name: '새 이름', description: '안녕하세요' })
  })

  it('should restore the saved values on 취소', async () => {
    renderPage()
    const name = (await screen.findByLabelText('채널 이름')) as HTMLInputElement
    fireEvent.change(name, { target: { value: '바꾸는 중' } })

    fireEvent.click(button('취소'))

    expect(name.value).toBe('하늘')
  })

  async function addLink(address: string) {
    fireEvent.click(await screen.findByRole('button', { name: '링크 추가' }))
    const input = screen.getByRole('textbox', { name: '링크 주소' })
    fireEvent.change(input, { target: { value: address } })
    fireEvent.click(screen.getByRole('button', { name: '추가' }))
    return input
  }

  function savedLinks() {
    return within(screen.getByRole('list', { name: '등록한 소셜 링크' }))
  }

  it('should show saved links in registration order', async () => {
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, links: [FIRST_LINK, SECOND_LINK] })
    renderPage()

    await screen.findByText(FIRST_LINK)
    expect(savedLinks().getAllByRole('listitem').map((item) => item.querySelector('span')?.textContent))
      .toEqual([FIRST_LINK, SECOND_LINK])
  })

  it('should append the trimmed URL and render the saved response', async () => {
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, links: [FIRST_LINK] })
    const responseLink = 'https://www.instagram.com/a'
    updateLinksMock.mockResolvedValue({ ...CHANNEL, links: [FIRST_LINK, responseLink] })
    renderPage()

    await addLink(`  ${SECOND_LINK}  `)

    await waitFor(() => expect(updateLinksMock).toHaveBeenCalledExactlyOnceWith([FIRST_LINK, SECOND_LINK]))
    expect(await screen.findByText(responseLink)).not.toBeNull()
    expect(savedLinks().queryByText(SECOND_LINK)).toBeNull()
  })

  it('should save only the remaining URL after removal', async () => {
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, links: [FIRST_LINK, SECOND_LINK] })
    updateLinksMock.mockResolvedValue({ ...CHANNEL, links: [SECOND_LINK] })
    renderPage()

    fireEvent.click(await screen.findByRole('button', { name: `${FIRST_LINK} 삭제` }))

    await waitFor(() => expect(updateLinksMock).toHaveBeenCalledExactlyOnceWith([SECOND_LINK]))
    await waitFor(() => expect(savedLinks().queryByText(FIRST_LINK)).toBeNull())
    expect(savedLinks().getByText(SECOND_LINK)).not.toBeNull()
  })

  it('should disable adding a link at five saved links', async () => {
    fetchMyChannelMock.mockResolvedValue({
      ...CHANNEL,
      links: [FIRST_LINK, SECOND_LINK, 'http://a.com', 'https://b.com', 'https://c.com'],
    })
    renderPage()

    const add = await screen.findByRole<HTMLButtonElement>('button', { name: '링크 추가' })
    expect(add.disabled).toBe(true)
  })

  it('should allow adding a fifth link when four links are saved', async () => {
    const four = [FIRST_LINK, SECOND_LINK, 'http://a.com', 'https://b.com']
    const fifth = 'https://c.com'
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, links: four })
    updateLinksMock.mockResolvedValue({ ...CHANNEL, links: [...four, fifth] })
    renderPage()

    const openEditor = await screen.findByRole<HTMLButtonElement>('button', { name: '링크 추가' })
    expect(openEditor.disabled).toBe(false)
    await addLink(fifth)

    await waitFor(() => expect(updateLinksMock).toHaveBeenCalledExactlyOnceWith([...four, fifth]))
    expect(await screen.findByText(fifth)).not.toBeNull()
  })

  it('should explain an invalid address without saving', async () => {
    renderPage()

    const input = await addLink('youtube.com/a')

    expect(updateLinksMock).not.toHaveBeenCalled()
    const error = screen.getByRole('alert')
    expect(error.textContent).toMatch(/http:\/\/.*https:\/\//)
    expect(input.compareDocumentPosition(error) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
  })

  it('should retain the saved links and show the server message when saving fails', async () => {
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, links: [FIRST_LINK] })
    updateLinksMock.mockRejectedValue(new ApiError(400, { message: '링크를 저장할 수 없습니다' }))
    renderPage()

    const input = await addLink(SECOND_LINK)

    const error = await screen.findByRole('alert')
    expect(error.textContent).toBe('링크를 저장할 수 없습니다')
    expect(input.compareDocumentPosition(error) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(savedLinks().getByText(FIRST_LINK)).not.toBeNull()
    expect(savedLinks().queryByText(SECOND_LINK)).toBeNull()
  })

  it('should preserve unsaved profile fields and the save button state when adding a link', async () => {
    updateLinksMock.mockResolvedValue({ ...CHANNEL, links: [FIRST_LINK] })
    renderPage()
    const name = await screen.findByLabelText<HTMLInputElement>('채널 이름')
    const description = screen.getByLabelText<HTMLTextAreaElement>('채널 소개')
    fireEvent.change(name, { target: { value: '저장 전 이름' } })
    fireEvent.change(description, { target: { value: '저장 전 소개' } })
    const saveWasDisabled = button('저장').disabled

    await addLink(FIRST_LINK)
    await screen.findByText(FIRST_LINK)

    expect([name.value, description.value, button('저장').disabled])
      .toEqual(['저장 전 이름', '저장 전 소개', saveWasDisabled])
    expect(updateChannelMock).not.toHaveBeenCalled()
  })
})
