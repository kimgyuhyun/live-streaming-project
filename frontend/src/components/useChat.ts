export interface ChatMessage {
  type: 'CHAT' | 'ERROR'
  nickname?: string
  text?: string
  badge: null
  sentAt?: number
  code?: 'LOGIN_REQUIRED' | 'INVALID_MESSAGE'
  message?: string
}

export function useChat(_channelId: number): {
  messages: ChatMessage[]
  send(text: string): void
} {
  throw new Error('not implemented')
}
