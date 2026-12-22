import type { ReactElement } from 'react'

function LiveCategoriesError(_props: { fetching: boolean; onRetry: () => void }): ReactElement {
  throw new Error('not implemented')
}

export default LiveCategoriesError
