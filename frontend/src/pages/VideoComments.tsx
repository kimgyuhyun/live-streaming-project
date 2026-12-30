import { createComment, deleteComment, editComment, fetchComment, fetchComments } from '../api/videoComments.ts'
import Comments, { type CommentSource } from '../components/Comments.tsx'

export default function VideoComments({ videoId, memberId }: { videoId: number; memberId?: number }) {
  const source: CommentSource = {
    queryKey: ['videoComments', videoId],
    list: (query, signal) => fetchComments(videoId, query, signal),
    get: id => fetchComment(videoId, id),
    create: (input, key) => createComment(videoId, input, key),
    edit: (id, input) => editComment(videoId, id, input),
    remove: id => deleteComment(videoId, id),
    codes: {
      gone: 'VIDEO_NOT_FOUND',
      notFound: 'VIDEO_COMMENT_NOT_FOUND',
      parentDeleted: 'VIDEO_COMMENT_PARENT_DELETED',
      conflict: 'VIDEO_COMMENT_CONFLICT',
      closed: 'VIDEO_COMMENT_CLOSED',
    },
    goneMessage: '볼 수 없는 동영상입니다',
  }
  return <Comments source={source} memberId={memberId} />
}
