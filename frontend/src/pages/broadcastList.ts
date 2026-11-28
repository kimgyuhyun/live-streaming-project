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

// request가 있고(더 보기) 응답 판 번호가 요청과 같으면 이어 붙이고, 아니면(첫 요청·판이 바뀜) 응답으로 새로 그린다
export function mergeBroadcastPage(
  state: BroadcastListState | null,
  request: BroadcastPageRequest | null,
  response: BroadcastListResponse,
): BroadcastListState {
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

export function nextBroadcastRequest(state: BroadcastListState): BroadcastPageRequest {
  return { snapshot: state.snapshot, offset: state.nextOffset }
}
