import { useNavigate } from 'react-router'
import type { Category } from '../api/categories.ts'
import { HeartIcon } from './icons.tsx'
import type { useCategoryFollows } from './useCategoryFollows.ts'
import styles from './CategoryFollowButton.module.css'

type Follows = ReturnType<typeof useCategoryFollows>

export function CategoryFollowButton({ category, follows }: { category: Category; follows: Follows }) {
  const navigate = useNavigate()
  const { memberId, waiting, changes, selected, toggle } = follows
  const state = changes[category.id]?.state
  const active = selected.has(category.id)
  const label = waiting ? '팔로우 확인 중' : active ? '팔로우 취소' : '팔로우'

  return (
    <button
      type="button"
      className={styles.button}
      aria-label={`${category.name} ${label}`}
      aria-pressed={waiting ? undefined : active}
      disabled={waiting || (state !== undefined && state !== 'rejected')}
      onClick={() => memberId === undefined ? navigate('/login') : void toggle(category, active)}
    >
      {waiting ? '…' : <HeartIcon filled={active} aria-hidden="true" />}
    </button>
  )
}

export function CategoryFollowNotice({ follows }: { follows: Follows }) {
  const { list, changes } = follows
  const rejected = Object.values(changes).filter(({ state }) => state === 'rejected')
  return (
    <>
      {list.isError && (
        <div role="alert">
          팔로우 상태를 확인하지 못했습니다.
          <button className={styles.retry} type="button" disabled={list.isFetching} onClick={() => void list.refetch()}>
            팔로우 목록 다시 시도
          </button>
        </div>
      )}
      {rejected.map(({ category }) => (
        <p role="alert" key={category.id}>{category.name} 팔로우를 변경하지 못했습니다. 버튼을 다시 눌러 주세요.</p>
      ))}
    </>
  )
}
