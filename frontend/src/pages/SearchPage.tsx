import { useInfiniteQuery } from '@tanstack/react-query'
import { Link, useLocation, useSearchParams } from 'react-router'
import { fetchChannelSearch, isValidSearchQuery, SEARCH_QUERY_GUIDANCE } from '../api/search.ts'
import styles from './SearchPage.module.css'

export default function SearchPage() {
  const [params] = useSearchParams()
  const { key } = useLocation()
  const q = params.get('q')?.trim() ?? ''
  const valid = isValidSearchQuery(q)
  const result = useInfiniteQuery({
    queryKey: ['channel-search', q, key],
    queryFn: ({ pageParam, signal }) => fetchChannelSearch(q, pageParam, signal),
    initialPageParam: 0,
    getNextPageParam: (lastPage, _pages, lastOffset) =>
      lastPage.hasMore ? lastOffset + lastPage.items.length : undefined,
    enabled: valid,
    retry: false,
    staleTime: Infinity,
  })
  const items = result.data?.pages.flatMap((page) => page.items) ?? []

  return (
    <section className={styles.page} aria-labelledby="channel-search-heading">
      <h1 id="channel-search-heading">채널 검색</h1>
      {!valid && <p role="alert">{SEARCH_QUERY_GUIDANCE}</p>}
      {valid && (
        <>
          {items.length > 0 && (
            <ul className={styles.results}>
              {items.map((channel, index) => (
                <li className={styles.result} key={`${channel.channelId}-${index}`}>
                  <Link to={`/channels/${channel.channelId}`}>{channel.name}</Link>
                  <span>팔로워 {channel.followerCount.toLocaleString('ko-KR')}명</span>
                  <span>{channel.live ? '방송 중' : '오프라인'}</span>
                </li>
              ))}
            </ul>
          )}
          {result.isFetching && <p role="status">채널을 불러오는 중입니다.</p>}
          {result.isPaused && <p role="status">인터넷 연결을 기다리는 중입니다.</p>}
          {result.isSuccess && items.length === 0 && !result.hasNextPage && <p>검색 결과가 없습니다.</p>}
          {result.isError ? (
            <div className={styles.action}>
              <p role="alert">채널을 불러오지 못했습니다.</p>
              <button
                type="button"
                disabled={result.isFetching}
                onClick={() => void (result.isFetchNextPageError ? result.fetchNextPage() : result.refetch())}
              >
                재시도
              </button>
            </div>
          ) : result.hasNextPage && (
            <div className={styles.action}>
              <button type="button" disabled={result.isFetching} onClick={() => void result.fetchNextPage()}>
                더 보기
              </button>
            </div>
          )}
        </>
      )}
    </section>
  )
}
