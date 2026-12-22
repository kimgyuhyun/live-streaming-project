import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router'
import { fetchCategories } from '../api/categories.ts'
import { GridIcon } from '../components/icons.tsx'
import styles from './CategoriesPage.module.css'

// 카테고리 목록. 누르면 그 카테고리로 거른 전체 방송으로 간다
function CategoriesPage() {
  const categories = useQuery({ queryKey: ['categories'], queryFn: fetchCategories, staleTime: Infinity, retry: false })

  return (
    <div className={styles.page}>
      <h1 className={styles.title}>카테고리</h1>
      {categories.isSuccess && (
        <ul className={styles.grid}>
          {categories.data.map(({ id, name }) => (
            <li key={id}>
              <Link className={styles.category} to={`/lives?categoryId=${id}`}>
                <GridIcon className={styles.icon} />
                <span className={styles.name}>{name}</span>
              </Link>
            </li>
          ))}
        </ul>
      )}
      {categories.isError && (
        <div className={styles.failure}>
          <p role="alert">카테고리를 불러오지 못했습니다.</p>
          <button
            className={styles.retry}
            type="button"
            onClick={() => categories.refetch()}
          >
            다시 시도
          </button>
        </div>
      )}
    </div>
  )
}

export default CategoriesPage
