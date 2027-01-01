import { useCallback, useEffect, useLayoutEffect, useRef } from 'react'

const NEAR_BOTTOM_PX = 32

function sizeOf(list: HTMLElement) {
  return `${list.clientWidth}x${list.clientHeight}`
}

// 채팅 목록이 맨 아래 근처에 있을 때만 새 글을 따라 내려간다. 위로 올려 읽는 중이면 그대로 둔다
export function useFollowLatest(messages: readonly unknown[]) {
  const listRef = useRef<HTMLDivElement>(null)
  const followingRef = useRef(true)
  const sizeRef = useRef('')

  const scrollToLatest = useCallback(() => {
    const list = listRef.current
    if (!list) return
    sizeRef.current = sizeOf(list)
    if (followingRef.current) list.scrollTop = list.scrollHeight
  }, [])

  // 화면에 그리기 전에 내린다. 늦으면 그사이 온 scroll 이벤트가 늘어난 높이만 보고 위로 올린 것으로 잘못 안다
  useLayoutEffect(scrollToLatest, [messages, scrollToLatest])

  // 칸 크기가 바뀌면(휴대폰 돌리기, 접었다 펴기) 사용자가 올리지 않아도 맨 아래에서 벗어난다
  useEffect(() => {
    const observer = new ResizeObserver(scrollToLatest)
    observer.observe(listRef.current!)
    return () => observer.disconnect()
  }, [scrollToLatest])

  const handleScroll = useCallback(() => {
    const list = listRef.current!
    // 칸 크기가 막 바뀌었으면 사용자가 올린 것이 아니다. 곧 ResizeObserver가 새 크기에 맞춰 내린다
    if (sizeOf(list) !== sizeRef.current) return
    followingRef.current = list.scrollHeight - list.scrollTop - list.clientHeight <= NEAR_BOTTOM_PX
  }, [])

  // 올려 둔 상태여도 다음에 목록이 바뀔 때 맨 아래로 내린다
  const follow = useCallback(() => {
    followingRef.current = true
  }, [])

  return { listRef, handleScroll, follow }
}
