import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import type { ReactNode } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  deleteChannelImage,
  fetchMyChannel,
  updateChannel,
  updateLinks,
  uploadChannelImage,
  type ChannelResponse,
} from '../api/channels.ts'
import { ApiError } from '../api/client.ts'
import { ImageRejectedError, prepareChannelImage } from '../components/prepareChannelImage.ts'
import ChannelManagePage from './ChannelManagePage.tsx'

vi.mock('../api/channels.ts', () => ({
  fetchMyChannel: vi.fn(),
  updateChannel: vi.fn(),
  updateLinks: vi.fn(),
  uploadChannelImage: vi.fn(),
  deleteChannelImage: vi.fn(),
}))
// 자르기는 prepareChannelImage.test.ts가 본다. 여기서는 잘린 결과를 정해 준다
vi.mock('../components/prepareChannelImage.ts', async (original) => ({
  ...(await original<typeof import('../components/prepareChannelImage.ts')>()),
  prepareChannelImage: vi.fn(),
}))

const fetchMyChannelMock = vi.mocked(fetchMyChannel)
const updateChannelMock = vi.mocked(updateChannel)
const updateLinksMock = vi.mocked(updateLinks)
const uploadMock = vi.mocked(uploadChannelImage)
const deleteMock = vi.mocked(deleteChannelImage)
const prepareMock = vi.mocked(prepareChannelImage)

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
  images: { profile: null, preview: null, banner: null },
}

const CROPPED = new Blob(['cropped'], { type: 'image/jpeg' })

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
  uploadMock.mockReset()
  deleteMock.mockReset()
  prepareMock.mockReset().mockResolvedValue(CROPPED)
  URL.createObjectURL = vi.fn(() => 'blob:cropped')
  URL.revokeObjectURL = vi.fn()
  fetchMyChannelMock.mockReset().mockResolvedValue(CHANNEL)
  updateChannelMock.mockReset().mockImplementation(() => changedOnServer({ ...CHANNEL, name: '새 이름' }))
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
    updateLinksMock.mockImplementation(() => changedOnServer({ ...CHANNEL, links: [FIRST_LINK, responseLink] }))
    renderPage()

    await addLink(`  ${SECOND_LINK}  `)

    await waitFor(() => expect(updateLinksMock).toHaveBeenCalledExactlyOnceWith([FIRST_LINK, SECOND_LINK]))
    expect(await screen.findByText(responseLink)).not.toBeNull()
    expect(savedLinks().queryByText(SECOND_LINK)).toBeNull()
  })

  it('should save only the remaining URL after removal', async () => {
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, links: [FIRST_LINK, SECOND_LINK] })
    updateLinksMock.mockImplementation(() => changedOnServer({ ...CHANNEL, links: [SECOND_LINK] }))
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
    updateLinksMock.mockImplementation(() => changedOnServer({ ...CHANNEL, links: [...four, fifth] }))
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
    updateLinksMock.mockImplementation(() => changedOnServer({ ...CHANNEL, links: [FIRST_LINK] }))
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

  // 화면을 떠났다가 돌아온다. 캐시는 그대로다
  function renderLeavable(client = new QueryClient()) {
    const screenOf = (page: ReactNode) => <QueryClientProvider client={client}>{page}</QueryClientProvider>
    const { rerender } = render(screenOf(<ChannelManagePage />))
    return { leave: () => rerender(screenOf(null)), comeBack: () => rerender(screenOf(<ChannelManagePage />)) }
  }

  it('should keep the saved name when only the description is saved after returning before the lookup finishes', async () => {
    updateChannelMock.mockResolvedValue({ ...CHANNEL, name: '새 이름' })
    const { leave, comeBack } = renderLeavable()
    const name = await screen.findByLabelText('채널 이름')
    fetchMyChannelMock.mockReturnValue(new Promise(() => {}))
    fireEvent.change(name, { target: { value: '새 이름' } })
    fireEvent.click(button('저장'))
    await waitFor(() => expect(fetchMyChannelMock).toHaveBeenCalledTimes(2))

    leave()
    comeBack()
    expect((await screen.findByLabelText<HTMLInputElement>('채널 이름')).value).toBe('새 이름')
    fireEvent.change(screen.getByLabelText('채널 소개'), { target: { value: '새 소개' } })
    fireEvent.click(button('저장'))

    await waitFor(() => expect(updateChannelMock).toHaveBeenLastCalledWith(7, { name: '새 이름', description: '새 소개' }))
  })

  it('should show the saved name when the save response arrives after returning to the page', async () => {
    const save = deferred<ChannelResponse>()
    updateChannelMock.mockReturnValue(save.promise)
    const { leave, comeBack } = renderLeavable()
    fireEvent.change(await screen.findByLabelText('채널 이름'), { target: { value: '새 이름' } })
    fireEvent.click(button('저장'))
    await waitFor(() => expect(updateChannelMock).toHaveBeenCalled())

    leave()
    comeBack()
    const name = await screen.findByLabelText<HTMLInputElement>('채널 이름')
    fetchMyChannelMock.mockResolvedValue({ ...CHANNEL, name: '새 이름' })
    await act(async () => save.resolve({ ...CHANNEL, name: '새 이름' }))

    await waitFor(() => expect(name.value).toBe('새 이름'))
  })

  it('should read my channel again when a link is saved while a lookup is held open', async () => {
    const client = new QueryClient()
    renderLeavable(client)
    const name = await screen.findByLabelText<HTMLInputElement>('채널 이름')
    fetchMyChannelMock.mockReturnValueOnce(new Promise(() => {}))
    void client.refetchQueries({ queryKey: ['myChannel'] })
    await waitFor(() => expect(fetchMyChannelMock).toHaveBeenCalledTimes(2))
    updateLinksMock.mockImplementation(() => changedOnServer({ ...CHANNEL, name: '새 이름', links: [FIRST_LINK] }))

    await addLink(FIRST_LINK)

    await waitFor(() => expect(name.value).toBe('새 이름'))
    expect(savedLinks().getByText(FIRST_LINK)).not.toBeNull()
  })

  it('should keep the unsaved name when the lookup after an image save fails', async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    renderLeavable(client)
    const box = await imageBox()
    const name = screen.getByLabelText<HTMLInputElement>('채널 이름')
    fireEvent.change(name, { target: { value: '바꾸는 중' } })
    pick(box)
    await waitFor(() => expect(shownImage(box)).toBe('blob:cropped'))
    uploadMock.mockResolvedValue(withImages('new'))
    fetchMyChannelMock.mockRejectedValue(new ApiError(500, { message: '조회 실패' }))

    press(box, '저장')
    await waitFor(() => expect(client.getQueryState(['myChannel'])?.status).toBe('error'))

    expect((await screen.findByLabelText<HTMLInputElement>('채널 이름')).value).toBe('바꾸는 중')
  })
})

type Label = '프로필 이미지' | '배너'

// 이미지 한 칸(그림·버튼·이유)
function imageBox(label: Label = '프로필 이미지') {
  return screen.findByRole('group', { name: label })
}

function pick(box: HTMLElement) {
  const input = box.querySelector('input[type="file"]') as HTMLInputElement
  fireEvent.change(input, { target: { files: [new File(['x'], 'a.jpg', { type: 'image/jpeg' })] } })
}

function shownImage(box: HTMLElement) {
  return box.querySelector('img')?.getAttribute('src') ?? null
}

function buttonsIn(box: HTMLElement) {
  return within(box).getAllByRole('button').map((element) => element.textContent)
}

function press(box: HTMLElement, name: string) {
  fireEvent.click(within(box).getByRole('button', { name }))
}

function withImages(profile: string | null, banner: string | null = null): ChannelResponse {
  return { ...CHANNEL, images: { profile, preview: null, banner } }
}

// 저장하거나 지운 뒤에는 서버의 채널 조회도 바뀐 값을 준다
async function changedOnServer(channel: ChannelResponse) {
  fetchMyChannelMock.mockResolvedValue(channel)
  return channel
}

function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>((done) => { resolve = done })
  return { promise, resolve }
}

describe('ChannelManagePage images', () => {
  it('should show the cropped image without uploading and offer only 저장 and 취소 when a file is picked', async () => {
    fetchMyChannelMock.mockResolvedValue(withImages('old'))
    renderPage()
    const box = await imageBox()
    expect(shownImage(box)).toBe('/images/old.jpg')
    expect(buttonsIn(box)).toEqual(['이미지 수정', '삭제'])

    pick(box)

    await waitFor(() => expect(shownImage(box)).toBe('blob:cropped'))
    expect(URL.createObjectURL).toHaveBeenCalledWith(CROPPED)
    expect(buttonsIn(box)).toEqual(['저장', '취소'])
    expect(uploadMock).not.toHaveBeenCalled()
  })

  it('should show the new image with 삭제 when the picked file is saved', async () => {
    uploadMock.mockImplementation(() => changedOnServer(withImages('new')))
    renderPage()
    const box = await imageBox()
    pick(box)
    await waitFor(() => expect(shownImage(box)).toBe('blob:cropped'))

    press(box, '저장')

    await waitFor(() => expect(shownImage(box)).toBe('/images/new.jpg'))
    expect(uploadMock.mock.calls).toEqual([['profile', CROPPED]])
    expect(buttonsIn(box)).toEqual(['이미지 수정', '삭제'])
  })

  it('should return to the previous image when 취소 is clicked', async () => {
    fetchMyChannelMock.mockResolvedValue(withImages('old'))
    renderPage()
    const box = await imageBox()
    pick(box)
    await waitFor(() => expect(shownImage(box)).toBe('blob:cropped'))

    press(box, '취소')

    expect(shownImage(box)).toBe('/images/old.jpg')
    expect(buttonsIn(box)).toEqual(['이미지 수정', '삭제'])
    expect(uploadMock).not.toHaveBeenCalled()
  })

  it('should show the default picture without asking when 삭제 is clicked', async () => {
    fetchMyChannelMock.mockResolvedValue(withImages('old'))
    deleteMock.mockImplementation(() => changedOnServer(withImages(null)))
    renderPage()
    const box = await imageBox()

    press(box, '삭제')

    await waitFor(() => expect(shownImage(box)).toBeNull())
    expect(box.querySelector('svg')).not.toBeNull()
    expect(deleteMock.mock.calls).toEqual([['profile']])
    expect(buttonsIn(box)).toEqual(['이미지 수정'])
  })

  it('should remove the banner and offer only 배너 추가 when 삭제 is clicked on the banner', async () => {
    fetchMyChannelMock.mockResolvedValue(withImages('face', 'wide'))
    deleteMock.mockImplementation(() => changedOnServer(withImages('face')))
    renderPage()
    const box = await imageBox('배너')
    expect(shownImage(box)).toBe('/images/wide.jpg')

    press(box, '삭제')

    await waitFor(() => expect(shownImage(box)).toBeNull())
    expect(deleteMock.mock.calls).toEqual([['banner']])
    expect(buttonsIn(box)).toEqual(['배너 추가'])
    expect(shownImage(await imageBox())).toBe('/images/face.jpg')
  })

  it('should label the banner button 배너 추가 without a banner and 배너 수정 with one, and show the file guidance for both kinds', async () => {
    renderPage()
    const empty = await imageBox('배너')
    expect(buttonsIn(empty)).toEqual(['배너 추가'])
    expect(empty.textContent).toContain('내 채널에 배너를 한 장 등록할 수 있습니다')
    expect(empty.textContent).toContain('파일 형식: JPG, PNG, WebP (5MB 이하)')
    expect((await imageBox()).textContent).toContain('파일 형식: JPG, PNG, WebP (5MB 이하)')
    cleanup()

    fetchMyChannelMock.mockResolvedValue(withImages(null, 'wide'))
    renderPage()
    expect(buttonsIn(await imageBox('배너'))).toEqual(['배너 수정', '삭제'])
  })

  it('should update both cached copies of my channel and read my info again when an image is saved', async () => {
    const fetchMe = vi.fn().mockResolvedValueOnce('이전').mockResolvedValue('새 정보')
    function Me() {
      return <p>{useQuery({ queryKey: ['me'], queryFn: fetchMe }).data as string}</p>
    }
    const client = new QueryClient()
    client.setQueryData(['myChannel', 1], CHANNEL)
    uploadMock.mockImplementation(() => changedOnServer(withImages('new')))
    render(
      <QueryClientProvider client={client}>
        <Me />
        <ChannelManagePage />
      </QueryClientProvider>,
    )
    expect(await screen.findByText('이전')).not.toBeNull()
    const box = await imageBox()
    pick(box)
    await waitFor(() => expect(shownImage(box)).toBe('blob:cropped'))

    press(box, '저장')

    expect(await screen.findByText('새 정보')).not.toBeNull()
    expect(client.getQueryData<ChannelResponse>(['myChannel'])?.images.profile).toBe('new')
    expect(client.getQueryData<ChannelResponse>(['myChannel', 1])?.images.profile).toBe('new')
  })

  it('should keep the unsaved channel name and the newer banner when the profile response arrives late', async () => {
    const profile = deferred<ChannelResponse>()
    uploadMock.mockImplementation((kind) =>
      kind === 'profile' ? profile.promise : changedOnServer(withImages(null, 'new-banner')))
    renderPage()
    const box = await imageBox()
    const banner = await imageBox('배너')
    const name = screen.getByLabelText('채널 이름') as HTMLInputElement
    fireEvent.change(name, { target: { value: '바꾸는 중' } })
    pick(box)
    pick(banner)
    await waitFor(() => expect([shownImage(box), shownImage(banner)]).toEqual(['blob:cropped', 'blob:cropped']))

    press(box, '저장')
    press(banner, '저장')
    await waitFor(() => expect(shownImage(banner)).toBe('/images/new-banner.jpg'))
    // 다시 읽은 값이 오기 전의 화면을 본다. 그 값이 덮어쓴 배너를 가리지 않게 한다
    fetchMyChannelMock.mockReturnValue(new Promise(() => {}))
    profile.resolve(withImages('new-profile', null))

    await waitFor(() => expect(shownImage(box)).toBe('/images/new-profile.jpg'))
    expect(shownImage(banner)).toBe('/images/new-banner.jpg')
    expect(name.value).toBe('바꾸는 중')
  })

  it('should keep the saved image when an older channel lookup answers afterwards', async () => {
    const client = new QueryClient()
    uploadMock.mockImplementation(() => changedOnServer(withImages('new')))
    render(
      <QueryClientProvider client={client}>
        <ChannelManagePage />
      </QueryClientProvider>,
    )
    const box = await imageBox()
    const older = deferred<ChannelResponse>()
    fetchMyChannelMock.mockReturnValue(older.promise)
    void client.refetchQueries({ queryKey: ['myChannel'] })
    await waitFor(() => expect(fetchMyChannelMock).toHaveBeenCalledTimes(2))
    pick(box)
    await waitFor(() => expect(shownImage(box)).toBe('blob:cropped'))

    press(box, '저장')
    await waitFor(() => expect(shownImage(box)).toBe('/images/new.jpg'))
    await act(async () => {
      older.resolve(withImages('old'))
      await older.promise
    })

    expect(shownImage(box)).toBe('/images/new.jpg')
  })

  it('should show the new channel name on returning to the page when the image response arrives while the lookup after the name save is held open', async () => {
    const client = new QueryClient()
    const upload = deferred<ChannelResponse>()
    uploadMock.mockReturnValue(upload.promise)
    updateChannelMock.mockResolvedValue({ ...CHANNEL, name: '새 이름' })
    const screenOf = (page: ReactNode) => <QueryClientProvider client={client}>{page}</QueryClientProvider>
    const { rerender } = render(screenOf(<ChannelManagePage />))
    const box = await imageBox()
    pick(box)
    await waitFor(() => expect(shownImage(box)).toBe('blob:cropped'))
    press(box, '저장')
    // 이름을 저장한 뒤의 첫 조회는 끝나지 않는다. 그다음부터는 저장한 값을 준다
    fetchMyChannelMock
      .mockReturnValueOnce(new Promise(() => {}))
      .mockResolvedValue({ ...withImages('new'), name: '새 이름' })
    fireEvent.change(screen.getByLabelText('채널 이름'), { target: { value: '새 이름' } })
    fireEvent.click(button('저장'))
    await waitFor(() => expect(fetchMyChannelMock).toHaveBeenCalledTimes(2))

    // 이미지 응답은 다른 화면에 있을 때 온다
    rerender(screenOf(null))
    await act(async () => upload.resolve(withImages('new')))
    await waitFor(() => expect(client.isFetching()).toBe(0))
    rerender(screenOf(<ChannelManagePage />))

    expect((await screen.findByLabelText<HTMLInputElement>('채널 이름')).value).toBe('새 이름')
    expect(shownImage(await imageBox())).toBe('/images/new.jpg')
  })

  it('should show the reason and keep the previous image without uploading when the picked file is rejected', async () => {
    fetchMyChannelMock.mockResolvedValue(withImages('old'))
    prepareMock.mockRejectedValue(new ImageRejectedError('5MB 이하의 파일을 골라 주세요'))
    renderPage()
    const box = await imageBox()

    pick(box)

    expect((await within(box).findByRole('alert')).textContent).toBe('5MB 이하의 파일을 골라 주세요')
    expect(shownImage(box)).toBe('/images/old.jpg')
    expect(buttonsIn(box)).toEqual(['이미지 수정', '삭제'])
    expect(uploadMock).not.toHaveBeenCalled()
  })

  it('should show the reason and keep the picked file for another try when saving fails', async () => {
    fetchMyChannelMock.mockResolvedValue(withImages('old'))
    uploadMock
      .mockRejectedValueOnce(new ApiError(503, { code: 'IMAGE_STORE_UNAVAILABLE', message: '저장할 수 없습니다' }))
      .mockImplementationOnce(() => changedOnServer(withImages('new')))
    renderPage()
    const box = await imageBox()
    pick(box)
    await waitFor(() => expect(shownImage(box)).toBe('blob:cropped'))
    press(box, '저장')
    expect((await within(box).findByRole('alert')).textContent).toBe('저장할 수 없습니다')
    expect(shownImage(box)).toBe('blob:cropped')

    press(box, '저장')

    await waitFor(() => expect(shownImage(box)).toBe('/images/new.jpg'))
    expect(uploadMock).toHaveBeenCalledTimes(2)
    expect(within(box).queryByRole('alert')).toBeNull()
  })

  it('should say the image is too large when nginx answers 413 without JSON', async () => {
    uploadMock.mockRejectedValue(new ApiError(413, '<html>413 Request Entity Too Large</html>'))
    renderPage()
    const box = await imageBox()
    pick(box)
    await waitFor(() => expect(shownImage(box)).toBe('blob:cropped'))

    press(box, '저장')

    expect((await within(box).findByRole('alert')).textContent).toBe('이미지가 너무 큽니다')
  })

  it('should keep the image and show the reason when deleting fails', async () => {
    fetchMyChannelMock.mockResolvedValue(withImages('old'))
    deleteMock.mockRejectedValue(new ApiError(500, { code: 'X', message: '지우지 못했습니다' }))
    renderPage()
    const box = await imageBox()

    press(box, '삭제')

    expect((await within(box).findByRole('alert')).textContent).toBe('지우지 못했습니다')
    expect(shownImage(box)).toBe('/images/old.jpg')
    expect(buttonsIn(box)).toEqual(['이미지 수정', '삭제'])
  })
})
