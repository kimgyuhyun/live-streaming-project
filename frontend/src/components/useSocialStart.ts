import { useMutation } from '@tanstack/react-query'
import { useEffect } from 'react'

// 이 시간이 지나도 화면이 그대로면 회사 화면으로 옮기다 멈춘 것으로 본다. 짧으면 옮기는 중에 다시 누를 수 있다
const LEAVING_LIMIT_MILLIS = 10_000

// 시작을 부르고 받은 회사 로그인 화면으로 옮긴다. 로그인과 연결이 함께 쓴다.
// blocked는 답을 받은 뒤에도 회사 화면이 뜰 때까지 true다. 다시 시작하면 먼저 받은 주소의 로그인이 끝나지 못한다
export function useSocialStart<T>(start: (variables: T) => Promise<{ url: string }>) {
  const { mutate, reset, error, isPending, isSuccess } = useMutation({
    mutationFn: start,
    onSuccess: ({ url }) => window.location.assign(url),
  })

  // 회사 화면에서 뒤로 가기로 돌아오면 브라우저가 떠날 때의 화면을 되살린다. 막아 둔 버튼을 다시 연다
  useEffect(() => {
    const unblock = (e: PageTransitionEvent) => {
      if (e.persisted) reset()
    }
    window.addEventListener('pageshow', unblock)
    return () => window.removeEventListener('pageshow', unblock)
  }, [reset])

  // 사용자가 이동을 멈추면(정지, Esc) 알려 주는 이벤트가 없어 시간으로 연다
  useEffect(() => {
    if (!isSuccess) return
    const timer = setTimeout(reset, LEAVING_LIMIT_MILLIS)
    return () => clearTimeout(timer)
  }, [isSuccess, reset])

  return { mutate, reset, error, blocked: isPending || isSuccess }
}
