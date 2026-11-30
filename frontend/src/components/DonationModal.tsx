import type { ReactElement } from 'react'

type Props = {
  channelId: number
  onClose: () => void
}

// 후원 팝업(#73). 충전 팝업과 같은 틀
function DonationModal({ channelId, onClose }: Props): ReactElement {
  void channelId
  void onClose
  throw new Error('not implemented')
}

export default DonationModal
