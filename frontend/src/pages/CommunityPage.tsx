import type { PostItem } from '../api/community.ts'

export default function CommunityPage(): React.JSX.Element {
  throw new Error('not implemented')
}

export function PostList(props: { channelId: number; memberId: number | null; manage: boolean }): React.JSX.Element {
  throw new Error('not implemented')
}

export function PostEditor(props: { post?: PostItem; onSaved: () => void; onCancel?: () => void }): React.JSX.Element {
  throw new Error('not implemented')
}

export function PostLikeButton(props: { post: PostItem; memberId: number | null }): React.JSX.Element {
  throw new Error('not implemented')
}
