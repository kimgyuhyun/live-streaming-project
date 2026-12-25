import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import ChannelBanner from './ChannelBanner.tsx'

afterEach(cleanup)

describe('ChannelBanner', () => {
  it('should show the uploaded banner, or nothing when there is none', () => {
    const { container, rerender } = render(<ChannelBanner image="banner1" />)
    expect(screen.getByRole('img', { name: '채널 배너' }).getAttribute('src')).toBe('/images/banner1.jpg')

    rerender(<ChannelBanner image={null} />)
    expect(container.innerHTML).toBe('')
  })

  it('should draw nothing when the banner fails to load', () => {
    const { container } = render(<ChannelBanner image="banner1" />)

    fireEvent.error(screen.getByRole('img', { name: '채널 배너' }))

    expect(container.innerHTML).toBe('')
  })
})
