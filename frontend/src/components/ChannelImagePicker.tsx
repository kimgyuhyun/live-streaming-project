import type { ReactNode } from 'react'
import type { ChannelImageKind, ChannelResponse } from '../api/channels.ts'

type Props = {
  kind: ChannelImageKind
  channel: ChannelResponse
  notes: string[]
}

function ChannelImagePicker(props: Props): ReactNode {
  throw new Error('not implemented')
}

export default ChannelImagePicker
