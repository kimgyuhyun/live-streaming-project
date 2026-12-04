import type { ChannelResponse } from './channels.ts'
import { api } from './client.ts'

export interface Category {
  id: number
  name: string
}

export function fetchCategories(): Promise<Category[]> {
  return api<Category[]>('/categories')
}

export function updateCategory(categoryId: number | null): Promise<ChannelResponse> {
  return api<ChannelResponse>('/studio/category', { method: 'PUT', body: JSON.stringify({ categoryId }) })
}
