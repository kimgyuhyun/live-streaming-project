import { api } from './client.ts'
import type { CommentPage, VisibleComment } from './videoComments.ts'

export type PostItem = {
  id: number
  channelId: number
  channelName: string
  body: string
  createdAt: string
  editedAt: string | null
  version: number
  likeCount: number
  commentCount: number
  liked: boolean
  canEdit: boolean
  canDelete: boolean
}

export type PostPage = { items: PostItem[]; nextCursor: string | null }
export type FollowingPost = Pick<PostItem, 'id' | 'channelId' | 'channelName' | 'createdAt' | 'likeCount' | 'commentCount'> & { preview: string }
export type FollowingPosts = { items: FollowingPost[] }

export function fetchPosts(channelId: number, cursor?: string, signal?: AbortSignal): Promise<PostPage> {
  const query = cursor ? '?' + new URLSearchParams({ cursor }) : ''
  return api(`/channels/${channelId}/posts${query}`, { signal })
}

export function fetchPost(id: number, signal?: AbortSignal): Promise<PostItem> {
  return api(`/posts/${id}`, { signal })
}

export function fetchFollowingPosts(signal?: AbortSignal): Promise<FollowingPosts> {
  return api('/me/following/posts', { signal })
}

export function createPost(body: string, requestKey: string): Promise<{ id: number }> {
  return api('/studio/posts', {
    method: 'POST',
    headers: { 'Idempotency-Key': requestKey },
    body: JSON.stringify({ body }),
  })
}

export function editPost(id: number, input: { body: string; version: number }): Promise<void> {
  return api(`/studio/posts/${id}`, { method: 'PATCH', body: JSON.stringify(input) })
}

export function deletePost(id: number): Promise<void> {
  return api(`/studio/posts/${id}`, { method: 'DELETE' })
}

export function likePost(id: number): Promise<void> {
  return api(`/posts/${id}/like`, { method: 'PUT' })
}

export function unlikePost(id: number): Promise<void> {
  return api(`/posts/${id}/like`, { method: 'DELETE' })
}

export function fetchPostComments(_postId: number, _query: { parentId?: number; cursor?: string }, _signal?: AbortSignal): Promise<CommentPage> {
  throw new Error('not implemented')
}

export function fetchPostComment(_postId: number, _commentId: number): Promise<VisibleComment> {
  throw new Error('not implemented')
}

export function createPostComment(_postId: number, _input: { body: string; parentId?: number }, _requestKey: string): Promise<{ id: number }> {
  throw new Error('not implemented')
}

export function editPostComment(_postId: number, _commentId: number, _input: { body: string; version: number }): Promise<void> {
  throw new Error('not implemented')
}

export function deletePostComment(_postId: number, _commentId: number): Promise<void> {
  throw new Error('not implemented')
}
