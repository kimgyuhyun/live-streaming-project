import { useQueryClient } from '@tanstack/react-query'
import {
  createPostComment, deletePostComment, editPostComment, fetchPostComment, fetchPostComments,
} from '../api/community.ts'
import Comments, { type CommentSource } from '../components/Comments.tsx'
import { refresh } from './communityRefresh.ts'

export default function CommunityComments({ postId, memberId }: { postId: number; memberId: number | null }) {
  const client = useQueryClient()
  const source: CommentSource = {
    queryKey: ['communityComments', postId],
    list: (query, signal) => fetchPostComments(postId, query, signal),
    get: id => fetchPostComment(postId, id),
    create: (input, key) => createPostComment(postId, input, key),
    edit: (id, input) => editPostComment(postId, id, input),
    remove: id => deletePostComment(postId, id),
    codes: {
      gone: 'COMMUNITY_POST_NOT_FOUND',
      notFound: 'COMMUNITY_COMMENT_NOT_FOUND',
      parentDeleted: 'COMMUNITY_COMMENT_PARENT_DELETED',
      conflict: 'COMMUNITY_COMMENT_CONFLICT',
    },
    goneMessage: '삭제된 게시글입니다',
    onGone: () => void refresh(client, postId),
    onCountChange: () => void refresh(client),
  }
  return <Comments source={source} memberId={memberId ?? undefined} />
}
