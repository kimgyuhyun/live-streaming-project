import { useState, type FormEvent } from 'react'
import { hasVisibleText, normalizeMessage, visibleLength } from '../pages/donationRules.ts'

const MESSAGE_MAX = 200
const MESSAGE_MAX_BYTES = 4000

// 서버도 같은 규칙과 문구로 거절한다. 문제가 없으면 null
function messageError(text: string): string | null {
  if (visibleLength(text) > MESSAGE_MAX) return '메시지는 1~200자여야 합니다'
  if (new TextEncoder().encode(text).length > MESSAGE_MAX_BYTES) return '메시지가 너무 깁니다. 이모지를 줄여 주세요'
  return null
}

// 채팅 입력칸. 보내지 못한 글은 입력칸에 남긴다. send는 보냈으면 true, onSent는 보낸 뒤에만 부른다
export function useChatInput(send: (text: string) => boolean, onSent: () => void) {
  const [message, setMessage] = useState('')
  const [error, setError] = useState<string | null>(null)

  function changeMessage(text: string) {
    setMessage(text)
    setError(null)
  }

  function handleSubmit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    // 공백이 수천 개 붙은 글을 그대로 보내면 서버가 받는 크기를 넘어 연결이 끊긴다
    const text = normalizeMessage(message)
    if (!hasVisibleText(text)) return
    const invalid = messageError(text)
    setError(invalid)
    if (invalid !== null || !send(text)) return
    onSent()
    setMessage('')
  }

  return { message, changeMessage, error, handleSubmit }
}
