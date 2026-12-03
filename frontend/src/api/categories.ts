import type { ChannelResponse } from './channels.ts'

export interface Category {
  id: number
  name: string
}

export function fetchCategories(): Promise<Category[]> {
  throw new Error('not implemented')
}

export function updateCategory(_categoryId: number | null): Promise<ChannelResponse> {
  throw new Error('not implemented')
}
