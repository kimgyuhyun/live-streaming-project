import { useState } from 'react'

// 플레이어 자리에 무엇을 보일지. 'ended' = 이 페이지에서 방송 중을 본 뒤 오프라인이 됨
export type BroadcastView = 'live' | 'offline' | 'ended'

// 채널 응답의 live가 올 때마다 다음 화면을 고른다.
// 방송 중을 본 적이 있을 때만 '종료됨'이다 — 처음부터 오프라인이면 '오프라인'
export function nextBroadcastView(previous: BroadcastView | null, live: boolean): BroadcastView {
  if (live) return 'live'
  return previous === 'live' || previous === 'ended' ? 'ended' : 'offline'
}

// 응답이 올 때마다 nextBroadcastView로 화면을 이어 간다. 아직 응답이 없으면 null.
// 'ended'는 이전 화면을 기억해야 나오므로 서버 값 하나로는 고를 수 없다.
// 채널을 옮기면 앞 채널에서 본 것은 잊는다
export function useBroadcastView(live: boolean | undefined, channelId: number): BroadcastView | null {
  const [view, setView] = useState<BroadcastView | null>(null)
  const [seen, setSeen] = useState<{ live: boolean | undefined; channelId: number }>({ live: undefined, channelId })
  // 렌더 중에 이전 값과 비교해 상태를 고친다(React 문서의 "prop이 바뀔 때 상태 조정" 방식)
  if (live !== seen.live || channelId !== seen.channelId) {
    setSeen({ live, channelId })
    const previous = channelId === seen.channelId ? view : null
    setView(live === undefined ? previous : nextBroadcastView(previous, live))
  }
  return view
}

// 방송 중이거나 방금 끝난 것을 봤을 때만 다시 묻는다. 오프라인 채널을 시청자 모두가 계속 묻지 않게 한다
export const LIVE_POLL_INTERVAL_MS = 5000
// 종료를 본 뒤 이 시간 동안은 방송이 다시 켜졌는지 묻는다(PRD viewer "종료 뒤 다시 켜진 방송")
export const RETURN_WAIT_MS = 60_000
const RETURN_POLL_INTERVAL_MS = 10_000

export function pollInterval(live: boolean | undefined, awaitingReturn = false): number | false {
  if (live) return LIVE_POLL_INTERVAL_MS
  return awaitingReturn ? RETURN_POLL_INTERVAL_MS : false
}

// 방송 중이면 "N명 시청 중", 아니면 null(보이지 않는다)(#39)
export function viewerCountLabel(live: boolean, viewerCount: number): string | null {
  return live ? `${viewerCount}명 시청 중` : null
}

// nginx /hls/ → MediaMTX. 원본 화질 하나(화질 자동 전환은 하지 않는다)
export function hlsUrl(channelId: number): string {
  return `/hls/live/${channelId}/index.m3u8`
}
