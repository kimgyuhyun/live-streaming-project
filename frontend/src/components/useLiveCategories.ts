import { useQuery } from '@tanstack/react-query'
import { fetchLiveCategories, type LiveCategory } from '../api/broadcasts.ts'

const TIMEOUT_MS = 3_000

export type LiveCategories = {
  // 받은 적 없으면 undefined. 실패해도 전에 받은 값은 남는다
  categories: LiveCategory[] | undefined
  // 마지막 조회가 실패했다. 다시 받는 동안에도 true이고 성공하면 false
  failed: boolean
  fetching: boolean
  refresh: () => void
}

// 3초 안에 답이 없으면 요청을 끊고 실패로 본다
async function fetchWithTimeout(): Promise<LiveCategory[]> {
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), TIMEOUT_MS)
  try {
    return await fetchLiveCategories(controller.signal)
  } finally {
    clearTimeout(timer)
  }
}

// 카테고리 숫자(#165, PRD viewer V6). 쓰는 칸들이 한 조회 결과를 나눠 써서 같은 화면의 숫자가 늘 같다.
// 칸이 화면에 붙을 때와 refresh를 부를 때만 받는다. 스스로 갱신하거나 재시도하지 않는다
export function useLiveCategories(): LiveCategories {
  const query = useQuery({
    queryKey: ['liveCategories'],
    queryFn: fetchWithTimeout,
    retry: false,
    refetchOnMount: 'always',
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    // 기본값은 오프라인이면 요청을 멈춰 두었다가 다시 연결될 때 보낸다. 바로 보내서 실패를 알린다
    networkMode: 'always',
  })

  return {
    categories: query.data,
    // 받은 값 없이 다시 받는 동안에는 상태가 pending으로 돌아가므로 실패한 적이 있는지도 본다
    failed: query.isError || (query.isPending && query.errorUpdateCount > 0),
    fetching: query.isFetching,
    // 이미 받는 중이면 그 요청을 같이 기다린다
    refresh: () => void query.refetch({ cancelRefetch: false }),
  }
}
