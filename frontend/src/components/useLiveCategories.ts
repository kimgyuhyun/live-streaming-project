import type { LiveCategory } from '../api/broadcasts.ts'

export type LiveCategories = {
  // 받은 적 없으면 undefined. 실패해도 전에 받은 값은 남는다
  categories: LiveCategory[] | undefined
  // 마지막 조회가 실패했다. 다시 받는 동안에도 true이고 성공하면 false
  failed: boolean
  fetching: boolean
  refresh: () => void
}

export function useLiveCategories(): LiveCategories {
  throw new Error('not implemented')
}
