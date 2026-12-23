import { describe, expect, it } from 'vitest'
import { formatViewers } from './formatViewers.ts'

describe('formatViewers', () => {
  it('should show the full number with commas under 10,000', () => {
    expect(formatViewers(9088)).toBe('9,088명')
  })

  it('should show 만 from 10,000', () => {
    expect(formatViewers(10240)).toBe('1만명')
  })

  it('should keep one decimal place in 만', () => {
    expect(formatViewers(28310)).toBe('2.8만명')
  })
})
