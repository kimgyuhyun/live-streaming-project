export type BannedWord = { id: number; word: string }

export function fetchBannedWords(): Promise<BannedWord[]> {
  throw new Error('not implemented')
}

export function addBannedWord(word: string): Promise<BannedWord> {
  void word
  throw new Error('not implemented')
}

export function deleteBannedWord(id: number): Promise<void> {
  void id
  throw new Error('not implemented')
}
