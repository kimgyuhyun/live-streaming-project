import type { ChannelResponse } from './channels.ts'
import { api } from './client.ts'

export interface Category {
  id: number
  name: string
}

export interface FollowedCategory extends Category {
  followedAt: string
}

export function fetchFollowingCategories(signal: AbortSignal): Promise<{ items: FollowedCategory[] }> {
  return api('/me/following/categories', { signal })
}

export function changeCategoryFollow(id: number, method: 'PUT' | 'DELETE', signal: AbortSignal): Promise<void> {
  return api(`/categories/${id}/follow`, { method, signal })
}

export function fetchCategories(): Promise<Category[]> {
  return api<Category[]>('/categories')
}

export function updateCategory(categoryId: number | null): Promise<ChannelResponse> {
  return api<ChannelResponse>('/studio/category', { method: 'PUT', body: JSON.stringify({ categoryId }) })
}
