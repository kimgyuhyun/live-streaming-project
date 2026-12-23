import { api } from './client.ts'

export type Audience = 'ALL' | 'FOLLOWERS'
export type SlowMode = { slowModeEnabled: boolean; slowModeSeconds: 3 | 5 | 10 | 30 | 60 }
export type ChatSettings = SlowMode & { audience: Audience }

const path = '/studio/chat-settings'

export function fetchChatSettings(): Promise<ChatSettings> {
  return api(path)
}

export function updateAudience(audience: Audience): Promise<ChatSettings> {
  return api(`${path}/audience`, { method: 'PUT', body: JSON.stringify({ audience }) })
}

export function updateSlowMode(mode: SlowMode): Promise<ChatSettings> {
  return api(`${path}/slow-mode`, { method: 'PUT', body: JSON.stringify(mode) })
}
