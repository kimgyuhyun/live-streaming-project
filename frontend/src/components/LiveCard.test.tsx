import { cleanup, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import LiveCard from './LiveCard.tsx'

afterEach(cleanup)

describe('LiveCard', () => {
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
