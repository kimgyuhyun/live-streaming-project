import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import LiveCard from './LiveCard.tsx'

afterEach(cleanup)

const THUMBNAIL = '/thumbnails/live/21.jpg'

function card(previewImage: string | null) {
  return <LiveCard channelId={21} live={{ title: '예시 방송', channelName: '예시 채널', previewImage }} />
}

// 카드가 지금 부르거나 보이고 있는 이미지 주소. 프로필은 기본 그림이라 들지 않는다
function requested(container: HTMLElement) {
  return [...container.querySelectorAll('img')].map((image) => image.getAttribute('src'))
}

function photo(container: HTMLElement) {
  return container.querySelector('img') as HTMLImageElement
}

describe('LiveCard', () => {
  it('should show the preview image instead of the thumbnail when the channel has one', () => {
    const { container } = render(card('stage'))
    expect(requested(container)).toEqual(['/images/stage.jpg'])

    fireEvent.load(photo(container))

    expect(requested(container)).toEqual(['/images/stage.jpg'])
    expect(photo(container).hidden).toBe(false)
    expect(screen.queryByRole('img', { name: '기본 썸네일' })).toBeNull()
  })

  it('should show the thumbnail when the channel has no preview image', () => {
    const { container } = render(card(null))
    expect(requested(container)).toEqual([THUMBNAIL])

    fireEvent.load(photo(container))

    expect(requested(container)).toEqual([THUMBNAIL])
    expect(photo(container).hidden).toBe(false)
    expect(screen.queryByRole('img', { name: '기본 썸네일' })).toBeNull()
  })

  it('should show the thumbnail and not request the preview again when the preview image fails to load', () => {
    const { container, rerender } = render(card('stage'))
    expect(requested(container)).toEqual(['/images/stage.jpg'])

    fireEvent.error(photo(container))
    expect(requested(container)).toEqual([THUMBNAIL])
    fireEvent.load(photo(container))
    rerender(card('stage'))

    expect(requested(container)).toEqual([THUMBNAIL])
    expect(photo(container).hidden).toBe(false)
    expect(screen.queryByRole('img', { name: '기본 썸네일' })).toBeNull()
  })

  it('should show the default picture when both the preview image and the thumbnail fail to load', () => {
    const { container, rerender } = render(card('stage'))
    expect(requested(container)).toEqual(['/images/stage.jpg'])

    fireEvent.error(photo(container))
    expect(requested(container)).toEqual([THUMBNAIL])
    fireEvent.error(photo(container))
    rerender(card('stage'))

    expect(requested(container)).toEqual([])
    expect(screen.getByRole('img', { name: '기본 썸네일' })).not.toBeNull()
  })

  it('should try the new preview image when the name changes after a failure', () => {
    const { container, rerender } = render(card('stage'))
    expect(requested(container)).toEqual(['/images/stage.jpg'])
    fireEvent.error(photo(container))
    expect(requested(container)).toEqual([THUMBNAIL])

    rerender(card('desk'))

    expect(requested(container)).toEqual(['/images/desk.jpg'])
  })

  it('should show the profile image of the channel', () => {
    const { container } = render(
      <LiveCard live={{ title: '예시 방송', channelName: '예시 채널', profileImage: 'owner' }} />,
    )

    expect(container.querySelector('img')?.getAttribute('src')).toBe('/images/owner.jpg')
  })

  it('should render the default thumbnail when no channel id is supplied', () => {
    const { container } = render(<LiveCard live={{ title: '예시 방송', channelName: '예시 채널' }} />)

    expect(screen.getByRole('img', { name: '기본 썸네일' })).not.toBeNull()
    expect(container.querySelector('img')).toBeNull()
  })
})
