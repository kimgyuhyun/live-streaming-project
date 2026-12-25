import type { QueryClient } from '@tanstack/react-query'

// 로그인한 직후. 이전 회원의 조회 값이 남지 않게 모두 비우고, 머리글에 쓸 내 정보만 기다린다
export async function enterAsMember(queryClient: QueryClient): Promise<void> {
  void queryClient.resetQueries({ predicate: (query) => query.queryKey[0] !== 'me' })
  await queryClient.resetQueries({ queryKey: ['me'] })
}
