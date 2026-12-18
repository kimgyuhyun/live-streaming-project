import { useEffect, useState } from 'react'
import { fetchCategories, type Category } from '../api/categories.ts'
import form from '../styles/form.module.css'
import { fetchBroadcastExplore, fetchBroadcasts, type BroadcastListResponse, type BroadcastSort } from '../api/broadcasts.ts'
import LiveCard from '../components/LiveCard.tsx'
import { mergeBroadcastPage, nextBroadcastRequest, type BroadcastListState } from './broadcastList.ts'
import { isValidChannelTag } from './channelTags.ts'
import styles from './LivesPage.module.css'

type Tab = 'live' | 'video'

type Continuation = { nextCursor?: string | null }
type Page = BroadcastListState & Continuation

function LivesPage() {
  const [tab, setTab] = useState<Tab>('live')
  const [categories, setCategories] = useState<Category[]>()
  const [categoryError, setCategoryError] = useState(false)
  const [categoryId, setCategoryId] = useState<number>()
  const [tags, setTags] = useState<string[]>([])
  const [sort, setSort] = useState<BroadcastSort>('VIEWERS_DESC')
  const [tagError, setTagError] = useState('')
  const [lives, setLives] = useState<Page | null>(null)
  const [failed, setFailed] = useState(false)
  const [request, setRequest] = useState<{ previous: Page | null }>({ previous: null })
  const [loading, setLoading] = useState(true)

  function loadCategories() {
    fetchCategories().then(setCategories, () => setCategoryError(true))
  }

  useEffect(() => {
    loadCategories()
  }, [])

  function load(previous: Page | null) {
    setFailed(false)
    setLoading(true)
    setLives(previous)
    setRequest({ previous })
  }

  useEffect(() => {
    const controller = new AbortController()
    const { signal } = controller
    const { previous } = request
    const position = previous && nextBroadcastRequest(previous)
    const response: Promise<BroadcastListResponse & Continuation> = categoryId !== undefined || tags.length > 0 || sort !== 'VIEWERS_DESC'
      ? fetchBroadcastExplore({ categoryId, tags, cursor: previous?.nextCursor, ...(sort !== 'VIEWERS_DESC' && { sort }) }, signal)
      : position ? fetchBroadcasts(position) : fetchBroadcasts()

    response.then((data) => {
      if (signal.aborted) return
      const page = mergeBroadcastPage(previous, position, data)
      setLives({ ...page, nextCursor: data.nextCursor })
      setLoading(false)
    }, () => {
      if (signal.aborted) return
      setFailed(true)
      setLoading(false)
    })
    return () => controller.abort()
  }, [categoryId, tags, sort, request])

  function changeTags(next: string[]) {
    setTagError('')
    setTags(next)
    load(null)
  }

  function addTag(value: string) {
    const tag = value.trim()
    if (!tag) return setTagError('태그를 입력해 주세요.')
    if (!isValidChannelTag(tag)) return setTagError('완성형 한글·영문·숫자 1~15자로 입력해 주세요.')
    if (tags.some((selected) => selected.toLowerCase() === tag.toLowerCase())) return setTagError('')
    if (tags.length >= 5) return setTagError('태그는 최대 5개까지 선택할 수 있습니다.')
    changeTags([...tags, tag])
  }

  return (
    <div className={styles.page}>
      <h1 className={styles.title}>전체 방송</h1>
      <div className={styles.tabs} role="tablist" aria-label="전체 방송">
        {(['live', 'video'] as const).map((value) => (
          <button
            key={value}
            className={`${styles.tab} ${tab === value ? styles.tabActive : ''}`}
            type="button"
            role="tab"
            aria-selected={tab === value}
            onClick={() => setTab(value)}
          >
            {value === 'live' ? '라이브' : '동영상'}
          </button>
        ))}
      </div>

      {tab === 'live' ? (
        <div className={styles.panel} role="tabpanel" aria-label="라이브">
          <div className={styles.filters}>
            {categoryError ? (
              <button className={styles.loadMoreButton} type="button" onClick={() => {
                setCategoryError(false)
                loadCategories()
              }}>카테고리 다시 시도</button>
            ) : (
              <select className={form.input} aria-label="카테고리" value={categoryId ?? ''} onChange={(event) => {
                setCategoryId(event.target.value ? Number(event.target.value) : undefined)
                load(null)
              }}>
                <option value="">전체</option>
                {categories?.map(({ id, name }) => <option key={id} value={id}>{name}</option>)}
              </select>
            )}
            <select className={form.input} aria-label="정렬" value={sort} onChange={(event) => {
              setSort(event.target.value as BroadcastSort)
              load(null)
            }}>
              <option value="VIEWERS_DESC">시청자순</option>
              <option value="VIEWERS_ASC">시청자역순</option>
              <option value="LATEST">최신순</option>
            </select>
            <input className={form.input} aria-label="태그" placeholder="태그 입력 후 Enter" onKeyDown={(event) => {
              if (event.key === 'Enter' && !event.nativeEvent.isComposing) {
                addTag(event.currentTarget.value)
                event.currentTarget.value = ''
              }
            }} />
            {tags.map((tag) => (
              <button key={tag} className={styles.loadMoreButton} type="button" aria-label={tag + ' 해제'}
                onClick={() => changeTags(tags.filter((value) => value !== tag))}>{tag} ×</button>
            ))}
          </div>
          {tagError && <p className={form.error} role="alert">{tagError}</p>}
          {lives &&
            (lives.items.length > 0 ? (
              <ul className={styles.grid}>
                {lives.items.map((live) => (
                  <li key={live.broadcastId}>
                    <LiveCard
                      live={{
                        title: live.title,
                        channelName: live.channelName,
                        viewers: live.viewerCount,
                        category: live.category,
                        tags: live.tags,
                      }}
                      to={`/channels/${live.channelId}`}
                      channelId={live.channelId}
                      onTagClick={addTag}
                    />
                  </li>
                ))}
              </ul>
            ) : lives.hasMore ? null : (
              <p className={styles.empty}>지금 방송 중인 채널이 없습니다</p>
            ))}
          {(failed || lives?.hasMore) && (
            <div className={styles.loadMore}>
              <button
                className={styles.loadMoreButton}
                type="button"
                onClick={() => load(lives)}
                disabled={loading}
              >
                {failed ? '다시 시도' : '더 보기'}
              </button>
            </div>
          )}
        </div>
      ) : (
        <div className={styles.panel} role="tabpanel" aria-label="동영상">
          <p className={styles.empty}>아직 동영상이 없습니다.</p>
        </div>
      )}
    </div>
  )
}

export default LivesPage
