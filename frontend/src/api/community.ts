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
  throw new Error('not implemented')
}

export function fetchPost(id: number, signal?: AbortSignal): Promise<PostItem> {
  throw new Error('not implemented')
}

export function fetchFollowingPosts(signal?: AbortSignal): Promise<FollowingPosts> {
  throw new Error('not implemented')
}

export function createPost(body: string, requestKey: string): Promise<{ id: number }> {
  throw new Error('not implemented')
}

export function editPost(id: number, input: { body: string; version: number }): Promise<void> {
  throw new Error('not implemented')
}

export function deletePost(id: number): Promise<void> {
  throw new Error('not implemented')
}

export function likePost(id: number): Promise<void> {
  throw new Error('not implemented')
}

export function unlikePost(id: number): Promise<void> {
  throw new Error('not implemented')
}
