import { QueryCache, QueryClient, type DefaultOptions } from '@tanstack/react-query'
import { ApiError } from './client.ts'

// 앱이 쓰는 QueryClient. 다시 조회하다 실패하면 받아 둔 값이 남아 화면이 그 값으로 계속 그린다.
// 401이면 로그인이 풀린 것이라 받아 둔 값을 버린다. 남겨 두면 다음 조회가 다른 오류로 실패할 때 이전 회원의 값이 다시 보인다
export function createQueryClient(defaultOptions?: DefaultOptions): QueryClient {
  return new QueryClient({
    defaultOptions,
    queryCache: new QueryCache({
      onError: (error, query) => {
        if (error instanceof ApiError && error.status === 401) query.setState({ data: undefined })
      },
    }),
  })
}
