import { api } from './client.ts'

export type VisibleComment = {
  id: number
  nickname: string
  body: string
  createdAt: string
  editedAt: string | null
  version: number
  canEdit: boolean
  canDelete: boolean
  hasReplies: boolean
  deleted: false
}

export type CommentItem = VisibleComment | { id: number; deleted: true; hasReplies: true }
export type CommentPage = {
  items: CommentItem[]
  nextCursor: string | null
  canWrite: boolean
  restrictionMessage: string | null
}

function path(videoId: number) {
  return `/videos/${videoId}/comments`
}

export function fetchComments(videoId: number, query: { parentId?: number; cursor?: string }, signal?: AbortSignal): Promise<CommentPage> {
  const params = new URLSearchParams()
  if (query.parentId !== undefined) params.set('parentId', String(query.parentId))
  if (query.cursor) params.set('cursor', query.cursor)
  return api(path(videoId) + (params.size ? '?' + params : ''), { signal })
}

export function fetchComment(videoId: number, commentId: number): Promise<VisibleComment> {
  return api(`${path(videoId)}/${commentId}`)
}

export function createComment(videoId: number, input: { body: string; parentId?: number }, requestKey: string): Promise<{ id: number }> {
  return api(path(videoId), {
    method: 'POST',
    headers: { 'Idempotency-Key': requestKey },
    body: JSON.stringify(input),
  })
}

export function editComment(videoId: number, commentId: number, input: { body: string; version: number }): Promise<void> {
  return api(`${path(videoId)}/${commentId}`, { method: 'PATCH', body: JSON.stringify(input) })
}

export function deleteComment(videoId: number, commentId: number): Promise<void> {
  return api(`${path(videoId)}/${commentId}`, { method: 'DELETE' })
}
