import type { ReactElement } from 'react'
import styles from './LiveCategoriesError.module.css'

// 카테고리 숫자를 받지 못했을 때 그 숫자를 쓰는 칸에 두는 안내. 다시 받는 동안에는 버튼만 누를 수 없다
function LiveCategoriesError({ fetching, onRetry }: { fetching: boolean; onRetry: () => void }): ReactElement {
  return (
    <div className={styles.failure}>
      <p role="alert">카테고리 숫자를 불러오지 못했습니다</p>
      <button className={styles.retry} type="button" onClick={onRetry} disabled={fetching}>
        다시 시도
      </button>
    </div>
  )
}

export default LiveCategoriesError
