import { cleanup, fireEvent, render } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import ProfileImage from './ProfileImage.tsx'

afterEach(cleanup)

function shown(container: HTMLElement) {
  return {
    photo: container.querySelector('img.photo')?.getAttribute('src') ?? null,
    icon: container.querySelector('svg.icon') !== null,
  }
}

function element(image: string | null | undefined) {
  return <ProfileImage image={image} iconClassName="icon" photoClassName="photo" />
}

describe('ProfileImage', () => {
  it('should show the uploaded image, or the default picture when there is none', () => {
    const { container, rerender } = render(element('first'))
    expect(shown(container)).toEqual({ photo: '/images/first.jpg', icon: false })

    rerender(element(null))
    expect(shown(container)).toEqual({ photo: null, icon: true })
  })

  it('should show the default picture when the image fails to load', () => {
    const { container } = render(element('first'))

    fireEvent.error(container.querySelector('img') as HTMLImageElement)

    expect(shown(container)).toEqual({ photo: null, icon: true })
  })

  it('should show the new image when the name changes after the previous one failed to load', () => {
    const { container, rerender } = render(element('first'))
    fireEvent.error(container.querySelector('img') as HTMLImageElement)

    rerender(element('second'))

    expect(shown(container)).toEqual({ photo: '/images/second.jpg', icon: false })
  })
})
