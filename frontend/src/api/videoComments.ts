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

export async function fetchComments(videoId: number, query: { parentId?: number; cursor?: string }, signal?: AbortSignal): Promise<CommentPage> {
  throw new Error('not implemented')
}
export async function fetchComment(videoId: number, commentId: number): Promise<VisibleComment> {
  throw new Error('not implemented')
}
export async function createComment(videoId: number, input: { body: string; parentId?: number }, requestKey: string): Promise<{ id: number }> {
  throw new Error('not implemented')
}
export async function editComment(videoId: number, commentId: number, input: { body: string; version: number }): Promise<void> {
  throw new Error('not implemented')
}
export async function deleteComment(videoId: number, commentId: number): Promise<void> {
  throw new Error('not implemented')
}
