import { api } from './client.ts'

export interface ReplayChatItem {
  id: string
  atMs: number
  type: 'CHAT' | 'DONATION'
  nickname: string
  text: string | null
  badge: 'STREAMER' | null
  amount: number | null
}

export interface ReplayChatPage {
  items: ReplayChatItem[]
  untilMs: number
  hasAny: boolean
}

export function fetchReplayChat(videoId: number, fromMs: number, withBefore: boolean, signal: AbortSignal): Promise<ReplayChatPage> {
  return api(`/videos/${videoId}/chat?fromMs=${fromMs}&withBefore=${withBefore}`, { signal, cache: 'no-store' })
}
