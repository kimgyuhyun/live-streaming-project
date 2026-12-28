import type { StudioVideo } from '../api/videos.ts'

interface Props {
  video: StudioVideo
  onClose: () => void
  onSaved: () => void
}

export default function VideoEditDialog({ video, onClose, onSaved }: Props) {
  throw new Error('not implemented')
}
