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
  _state: BroadcastListState | null,
  _request: BroadcastPageRequest | null,
  _response: BroadcastListResponse,
): BroadcastListState {
  throw new Error('not implemented')
}

export function nextBroadcastRequest(_state: BroadcastListState): BroadcastPageRequest {
  throw new Error('not implemented')
}
