import { useQuery, type UseQueryResult } from '@tanstack/react-query'
import { fetchSocialLoginOptions, type SocialLoginOptions } from '../api/auth.ts'

// 켜진 회사와 가입 가능 여부. 로그인·가입 화면과 버튼이 함께 쓴다.
// 다시 시도하지 않는다. 실패해도 회원가입은 그대로 보여야 해서 오래 기다리지 않는다
export function useSocialLoginOptions(): UseQueryResult<SocialLoginOptions> {
  return useQuery({ queryKey: ['socialLoginOptions'], queryFn: () => fetchSocialLoginOptions(), retry: false })
}

// 회원가입 링크와 양식을 보일지. 조회가 끝나기 전에는 undefined다. 먼저 그리면 막은 환경에서 보였다 사라진다.
// 조회가 실패하면 보인다. 막는 것은 서버가 한다.
// isError로 보면 안 된다. 실패한 조회를 다시 부르는 동안 false로 돌아가 입력하던 양식이 사라진다
export function signUpOpenIn(options: UseQueryResult<SocialLoginOptions>): boolean | undefined {
  if (options.data) return options.data.signupEnabled
  return options.isFetched ? true : undefined
}
