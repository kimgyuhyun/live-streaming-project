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
  throw new Error('not implemented')
}
