import type { ReactElement } from 'react'

function BannedWords({ memberId }: { memberId: number }): ReactElement {
  void memberId
  throw new Error('not implemented')
}

export default BannedWords
