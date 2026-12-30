import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import type { LiveCategory } from '../api/broadcasts.ts'
import { fetchCategories } from '../api/categories.ts'
import { CategoryFollowButton, CategoryFollowNotice } from '../components/CategoryFollowButton.tsx'
import { useCategoryFollows } from '../components/useCategoryFollows.ts'
import { GridIcon } from '../components/icons.tsx'
import LiveCategoriesError from '../components/LiveCategoriesError.tsx'
import { useLiveCategories } from '../components/useLiveCategories.ts'
import { formatViewers } from './formatViewers.ts'
import styles from './CategoriesPage.module.css'

// 카테고리 목록. 방송 중인 카테고리를 서버가 준 인기순으로 먼저, 나머지는 정해진 순서로 이름만 둔다(#166, PRD viewer V6).
// 누르면 그 카테고리로 거른 전체 방송으로 간다
function CategoriesPage() {
  const follows = useCategoryFollows()
  const names = useQuery({ queryKey: ['categories'], queryFn: fetchCategories, staleTime: Infinity, retry: false })
  const { categories: live, failed, fetching, refresh } = useLiveCategories()
  const [drawn, setDrawn] = useState(false)

  // 받은 숫자가 없으면 숫자 조회가 끝난 뒤에 그린다. 이름부터 그리면 숫자가 온 순간 순서가 바뀌어 다른 카테고리를 누를 수 있다.
  // 이미 그린 목록은 숫자를 다시 받는 동안에도 남긴다
  const ready = names.isSuccess && (live !== undefined || !fetching || drawn)
  if (ready && !drawn) setDrawn(true)

  const liveIds = new Set(live?.map(({ categoryId }) => categoryId))

  function retry() {
    void names.refetch()
    if (failed) refresh()
  }

  return (
    <div className={styles.page}>
      <h1 className={styles.title}>카테고리</h1>
      {ready && failed && <LiveCategoriesError fetching={fetching} onRetry={refresh} />}
      {ready && <CategoryFollowNotice follows={follows} />}
      {ready && (
        <ul className={styles.grid}>
          {live?.map((category) => (
            <li key={category.categoryId}>
              <CategoryLink id={category.categoryId} name={category.name} live={category} />
              <CategoryFollowButton category={{ id: category.categoryId, name: category.name }} follows={follows} />
            </li>
          ))}
          {names.data
            .filter(({ id }) => !liveIds.has(id))
            .map(({ id, name }) => (
              <li key={id}>
                <CategoryLink id={id} name={name} />
                <CategoryFollowButton category={{ id, name }} follows={follows} />
              </li>
            ))}
        </ul>
      )}
      {names.isError && (
        <div className={styles.failure}>
          <p role="alert">카테고리를 불러오지 못했습니다.</p>
          <button className={styles.retry} type="button" onClick={retry}>
            다시 시도
          </button>
        </div>
      )}
    </div>
  )
}

function CategoryLink({ id, name, live }: { id: number; name: string; live?: LiveCategory }) {
  return (
    <Link className={styles.category} to={`/lives?categoryId=${id}`}>
      <GridIcon className={styles.icon} />
      <span className={styles.text}>
        <span className={styles.name}>{name}</span>
        {live && (
          <span className={styles.numbers}>
            {live.viewerCount !== undefined && <span>{formatViewers(live.viewerCount)}</span>}
            <span>라이브 {live.liveCount.toLocaleString('ko-KR')}개</span>
          </span>
        )}
      </span>
    </Link>
  )
}

export default CategoriesPage
