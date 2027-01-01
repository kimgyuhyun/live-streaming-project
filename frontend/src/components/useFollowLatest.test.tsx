import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { useFollowLatest } from './useFollowLatest.ts'

const MESSAGES: string[] = []

function List() {
  const { listRef, handleScroll } = useFollowLatest(MESSAGES)
  return <div ref={listRef} onScroll={handleScroll} data-testid="list" />
}

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe('useFollowLatest', () => {
  // 높이 1000인 목록을 보이는 높이 100으로 그린 뒤, 칸 크기가 바뀐 것을 알린다
  function renderList() {
    let resize!: () => void
    vi.stubGlobal('ResizeObserver', class {
      constructor(callback: () => void) { resize = callback }
      observe() {}
      disconnect() {}
    })
    render(<List />)
    const list = screen.getByTestId('list')
    Object.defineProperty(list, 'clientHeight', { value: 100, writable: true })
    Object.defineProperty(list, 'scrollHeight', { value: 1000 })
    // 브라우저는 지켜보기 시작할 때도 한 번 알린다
    act(() => resize())
    return { list, resize: () => act(() => resize()) }
  }

  it('should stay at the bottom when the list is resized while following', () => {
    const { list, resize } = renderList()
    list.scrollTop = 900
    fireEvent.scroll(list)
    list.scrollTop = 820

    resize()

    expect(list.scrollTop).toBe(1000)
  })

  it('should keep following when a scroll event arrives after the list shrinks but before the resize is observed', () => {
    const { list, resize } = renderList()
    list.scrollTop = 900
    fireEvent.scroll(list)
    Object.assign(list, { clientHeight: 60 })
    fireEvent.scroll(list)

    resize()

    expect(list.scrollTop).toBe(1000)
  })

  it('should keep following when resizing the list also lowers the scroll position before the resize is observed', () => {
    const { list, resize } = renderList()
    list.scrollTop = 900
    fireEvent.scroll(list)
    Object.assign(list, { clientHeight: 60 })
    list.scrollTop = 800
    fireEvent.scroll(list)

    resize()

    expect(list.scrollTop).toBe(1000)
  })

  it('should keep the position when the list is resized while reading older messages', () => {
    const { list, resize } = renderList()
    list.scrollTop = 300
    fireEvent.scroll(list)

    resize()

    expect(list.scrollTop).toBe(300)
  })
})
