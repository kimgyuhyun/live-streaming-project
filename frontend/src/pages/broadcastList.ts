import type { BroadcastItem, BroadcastListResponse, BroadcastPageRequest } from '../api/broadcasts.ts'

// 서버가 한 묶음에 꺼내는 판의 자리 수(BroadcastListService.PAGE_SIZE)
export const BROADCAST_PAGE_SIZE = 20

// nextOffset은 다음 "더 보기"가 물을 판의 자리. 끝난 방송이 걸러져 받은 개수가 20보다 적어도 자리는 20씩 나아간다
export interface BroadcastListState {
  snapshot: number | null
  items: BroadcastItem[]
  hasMore: boolean
  nextOffset: number
}

// 메인이 첫 묶음을 다시 읽는 간격. 서버가 순위 판을 새로 만드는 주기(ViewerCountScheduler, 5초)와 같다
export const FIRST_BATCH_REFRESH_MS = 5000

// request가 있고(더 보기) 응답 판 번호가 요청과 같으면 이어 붙이고, 아니면(첫 요청·판이 바뀜) 응답으로 새로 그린다
// 더 보기를 기다리는 사이 목록이 다른 판으로 새로 그려졌으면 늦게 온 묶음은 버린다(판이 섞이지 않게)
export function mergeBroadcastPage(
  state: BroadcastListState | null,
  request: BroadcastPageRequest | null,
  response: BroadcastListResponse,
): BroadcastListState {
  if (state && request && state.snapshot !== request.snapshot) return state
  if (state && request && response.snapshot === request.snapshot) {
    return {
      snapshot: response.snapshot,
      items: [...state.items, ...response.items],
      hasMore: response.hasMore,
      nextOffset: request.offset + BROADCAST_PAGE_SIZE,
    }
  }
  // 첫 요청이거나 판이 바뀌었다 — 서버는 이때 언제나 첫 묶음을 준다
  return { snapshot: response.snapshot, items: response.items, hasMore: response.hasMore, nextOffset: BROADCAST_PAGE_SIZE }
}

// 첫 묶음만 보고 있을 때만 다시 읽는다. 더 보기로 펼친 목록은 새 판으로 다시 그리면 첫 묶음으로 접히므로 두고 본다
export function shouldRefreshFirstBatch(state: BroadcastListState): boolean {
  return state.nextOffset === BROADCAST_PAGE_SIZE
}

export function nextBroadcastRequest(state: BroadcastListState): BroadcastPageRequest {
  return { snapshot: state.snapshot, offset: state.nextOffset }
}
