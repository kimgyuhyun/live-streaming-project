export type Audience = 'ALL' | 'FOLLOWERS'
export type SlowMode = { slowModeEnabled: boolean; slowModeSeconds: 3 | 5 | 10 | 30 | 60 }
export type ChatSettings = SlowMode & { audience: Audience }

export async function fetchChatSettings(): Promise<ChatSettings> {
  throw new Error('not implemented')
}

export async function updateAudience(audience: Audience): Promise<ChatSettings> {
  throw new Error('not implemented')
}

export async function updateSlowMode(mode: SlowMode): Promise<ChatSettings> {
  throw new Error('not implemented')
}
