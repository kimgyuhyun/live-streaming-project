import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router'
import { ApiError, errorMessage } from '../api/client.ts'
import { fetchMe } from '../api/members.ts'
import { clearHistory, fetchHistory, removeHistory } from '../api/videos.ts'
import VideoCard from '../components/VideoCard.tsx'
import { writeHistory } from './videoHistory.ts'
import styles from './AccountPages.module.css'

function WatchHistoryPage() {
  const me = useQuery({ queryKey: ['me'], queryFn: fetchMe, retry: false })
  if (me.isPending) return <p>불러오는 중입니다</p>
  if (!me.data || (me.error instanceof ApiError && me.error.status === 401)) return <Link to="/login">로그인</Link>
  return <History key={me.data.id} memberId={me.data.id} />
}

function History({ memberId }: { memberId: number }) {
  const client = useQueryClient()
  const queryKey = ['watchHistory', memberId]
  const query = useInfiniteQuery({
    queryKey,
    queryFn: ({ pageParam }) => fetchHistory(pageParam, memberId),
    initialPageParam: 0,
    getNextPageParam: (last, pages) => last.hasMore ? pages.length * 20 : undefined,
    retry: false,
  })
  const remove = useMutation({
    mutationFn: (id?: number) => writeHistory(memberId, () =>
      id === undefined ? clearHistory(memberId) : removeHistory(id, memberId)),
    onSuccess: () => client.invalidateQueries({ queryKey }),
  })
  if (query.error instanceof ApiError && [401, 403].includes(query.error.status)) {
    return <Link to="/login">로그인</Link>
  }
  const items = query.data?.pages.flatMap((page) => page.items) ?? []
  const videos = [...new Map(items.map((video) => [video.id, video])).values()]
  return (
    <div className={styles.page}>
      <div className={styles.historyHead}>
        <h1 className={styles.title}>최근 시청 영상</h1>
        {videos.length > 0 && (
          <button type="button" disabled={remove.isPending} onClick={() => remove.mutate()}>모두 지우기</button>
        )}
      </div>
      <div className={styles.panel}>
        {query.isPending && <p>불러오는 중입니다</p>}
        {query.isSuccess && !videos.length && <p className={styles.empty}>최근 시청 영상이 없습니다</p>}
        {remove.isError && <p role="alert">{errorMessage(remove.error)}</p>}
        <ul className={styles.videoGrid}>
          {videos.map((video) => (
            <li key={video.id}>
              <Link to={`/videos/${video.id}`}>
                <VideoCard video={video} channelName={video.channel.name} positionSeconds={video.positionSeconds} />
              </Link>
              <button type="button" disabled={remove.isPending} onClick={() => remove.mutate(video.id)}
                aria-label={`${video.title} 기록 지우기`}>지우기</button>
            </li>
          ))}
        </ul>
        {query.isError ? (
          <div role="alert">
            {errorMessage(query.error)}
            <button type="button" onClick={() => void (query.isFetchNextPageError ? query.fetchNextPage() : query.refetch())}>
              다시 시도
            </button>
          </div>
        ) : query.hasNextPage && (
          <button type="button" onClick={() => void query.fetchNextPage()} disabled={query.isFetching}>더보기</button>
        )}
      </div>
    </div>
  )
}

export default WatchHistoryPage
