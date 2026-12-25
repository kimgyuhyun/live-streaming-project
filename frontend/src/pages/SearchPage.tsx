import { useInfiniteQuery } from '@tanstack/react-query'
import { Link, useLocation, useSearchParams } from 'react-router'
import { fetchBroadcastSearch, fetchChannelSearch, isValidSearchQuery, SEARCH_QUERY_GUIDANCE } from '../api/search.ts'
import LiveCard from '../components/LiveCard.tsx'
import ProfileImage from '../components/ProfileImage.tsx'
import styles from './SearchPage.module.css'

export default function SearchPage() {
  const [params] = useSearchParams()
  const { key } = useLocation()
  const q = params.get('q')?.trim() ?? ''
  const valid = isValidSearchQuery(q)
  const broadcastResult = useInfiniteQuery({
    queryKey: ['broadcast-search', q, key],
    queryFn: ({ pageParam, signal }) => fetchBroadcastSearch(q, pageParam, signal),
    initialPageParam: null as string | null,
    getNextPageParam: (lastPage) => lastPage.nextCursor ?? undefined,
    enabled: valid,
    retry: false,
    staleTime: Infinity,
  })
  const channelResult = useInfiniteQuery({
    queryKey: ['channel-search', q, key],
    queryFn: ({ pageParam, signal }) => fetchChannelSearch(q, pageParam, signal),
    initialPageParam: 0,
    getNextPageParam: (lastPage, _pages, lastOffset) =>
      lastPage.hasMore ? lastOffset + lastPage.items.length : undefined,
    enabled: valid,
    retry: false,
    staleTime: Infinity,
  })
  const channelItems = channelResult.data?.pages.flatMap((page) => page.items) ?? []
  const broadcastPages = broadcastResult.data?.pages ?? []
  let firstPageOfSnapshot = broadcastPages.length - 1
  while (firstPageOfSnapshot > 0 &&
    broadcastPages[firstPageOfSnapshot - 1].snapshot === broadcastPages[firstPageOfSnapshot].snapshot) {
    firstPageOfSnapshot--
  }
  const broadcasts = broadcastPages.slice(firstPageOfSnapshot).flatMap((page) => page.items)

  return (
    <section className={styles.page} aria-labelledby="search-heading">
      <h1 id="search-heading">검색 결과</h1>
      {!valid && <p role="alert">{SEARCH_QUERY_GUIDANCE}</p>}
      {valid && (
        <>
          <section className={styles.group} aria-labelledby="broadcast-search-heading">
            <h2 id="broadcast-search-heading">방송 중</h2>
            {broadcasts.length > 0 && (
              <ul className={styles.broadcasts}>
                {broadcasts.map((broadcast) => (
                  <li key={broadcast.broadcastId}>
                    <LiveCard
                      channelId={broadcast.channelId}
                      to={`/channels/${broadcast.channelId}`}
                      live={{
                        title: broadcast.title,
                        channelName: broadcast.channelName,
                        viewers: broadcast.viewerCount,
                        category: broadcast.category,
                        tags: broadcast.tags,
                        profileImage: broadcast.profileImage,
                        previewImage: broadcast.previewImage,
                      }}
                    />
                  </li>
                ))}
              </ul>
            )}
            {broadcastResult.isFetching && <p role="status">방송을 불러오는 중입니다.</p>}
            {broadcastResult.isPaused && <p role="status">방송 검색은 인터넷 연결을 기다리는 중입니다.</p>}
            {broadcastResult.isSuccess && broadcasts.length === 0 && !broadcastResult.hasNextPage &&
              <p>방송 검색 결과가 없습니다.</p>}
            {broadcastResult.isError ? (
              <div className={styles.action}>
                <p role="alert">방송을 불러오지 못했습니다.</p>
                <button
                  type="button"
                  disabled={broadcastResult.isFetching}
                  onClick={() => void (broadcastResult.isFetchNextPageError
                    ? broadcastResult.fetchNextPage()
                    : broadcastResult.refetch())}
                >
                  재시도
                </button>
              </div>
            ) : broadcastResult.hasNextPage && (
              <div className={styles.action}>
                <button
                  type="button"
                  disabled={broadcastResult.isFetching}
                  onClick={() => void broadcastResult.fetchNextPage()}
                >
                  더 보기
                </button>
              </div>
            )}
          </section>
          <section className={styles.group} aria-labelledby="channel-search-heading">
            <h2 id="channel-search-heading">채널</h2>
            {channelItems.length > 0 && (
              <ul className={styles.results}>
                {channelItems.map((channel, index) => (
                  <li className={styles.result} key={`${channel.channelId}-${index}`}>
                    <ProfileImage
                      image={channel.profileImage}
                      iconClassName={styles.avatar}
                      photoClassName={`${styles.avatar} ${styles.avatarPhoto}`}
                    />
                    <Link to={`/channels/${channel.channelId}`}>{channel.name}</Link>
                    <span>팔로워 {channel.followerCount.toLocaleString('ko-KR')}명</span>
                    <span>{channel.live ? '방송 중' : '오프라인'}</span>
                  </li>
                ))}
              </ul>
            )}
            {channelResult.isFetching && <p role="status">채널을 불러오는 중입니다.</p>}
            {channelResult.isPaused && <p role="status">인터넷 연결을 기다리는 중입니다.</p>}
            {channelResult.isSuccess && channelItems.length === 0 && !channelResult.hasNextPage && <p>검색 결과가 없습니다.</p>}
            {channelResult.isError ? (
              <div className={styles.action}>
                <p role="alert">채널을 불러오지 못했습니다.</p>
                <button
                  type="button"
                  disabled={channelResult.isFetching}
                  onClick={() => void (channelResult.isFetchNextPageError ? channelResult.fetchNextPage() : channelResult.refetch())}
                >
                  재시도
                </button>
              </div>
            ) : channelResult.hasNextPage && (
              <div className={styles.action}>
                <button type="button" disabled={channelResult.isFetching} onClick={() => void channelResult.fetchNextPage()}>
                  더 보기
                </button>
              </div>
            )}
          </section>
        </>
      )}
    </section>
  )
}
