import { api } from './client.ts'

export type BannedWord = { id: number; word: string }

const path = '/studio/chat-banned-words'

// 내 채널의 금칙어를 최근에 등록한 순으로 모두(100개까지)
export function fetchBannedWords(): Promise<BannedWord[]> {
  return api(path)
}

export function addBannedWord(word: string): Promise<BannedWord> {
  return api(path, { method: 'POST', body: JSON.stringify({ word }) })
}

// 이미 지운 금칙어여도 204
export async function deleteBannedWord(id: number): Promise<void> {
  await api<null>(`${path}/${id}`, { method: 'DELETE' })
}
