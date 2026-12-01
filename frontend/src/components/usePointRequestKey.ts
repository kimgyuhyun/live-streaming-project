import { useRef } from 'react'
import { keepsKey } from '../api/pointRequest.ts'

// 충전·후원 팝업의 Idempotency-Key(#74, PRD donation D2). 누를 때 만들고, 성공하거나 서버가 결과를 준 실패를 받을 때까지
// 같은 키를 쓴다(응답을 못 받은 채 다시 누르면 같은 요청이다). 금액·메시지를 바꾸면 다른 요청이라 버린다.
// 팝업을 닫았다 열면 새 컴포넌트라 새 키다
export function usePointRequestKey() {
  const key = useRef<string | null>(null)
  return {
    take(): string {
      key.current ??= crypto.randomUUID()
      return key.current
    },
    // 성공이면 error 없이 부른다
    settle(error?: unknown) {
      if (error === undefined || !keepsKey(error)) key.current = null
    },
    reset() {
      key.current = null
    },
  }
}
