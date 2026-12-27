import { useInfiniteQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { fetchChannelVideos } from '../api/videos.ts'
import { errorMessage } from '../api/client.ts'
import styles from './ChannelVideos.module.css'
import { ChevronDownIcon, RefreshIcon } from './icons.tsx'
import VideoCard from './VideoCard.tsx'

function ChannelVideos({ channelId }: { channelId: number }) {
  const [limit, setLimit] = useState(4)
  const query = useInfiniteQuery({
    queryKey: ['channelVideos', channelId],
    initialPageParam: 0,
    queryFn: ({ pageParam }) => fetchChannelVideos(channelId, pageParam),
    getNextPageParam: (last, pages) => last.hasMore ? pages.length * 20 : undefined,
  })
  const items = query.data?.pages.flatMap((page) => page.items) ?? []
  const videos = [...new Map(items.map((video) => [video.id, video])).values()]
  const more = () => {
    if (limit === 4) setLimit(8)
    else if (limit === 8) setLimit(Infinity)
    else void query.fetchNextPage()
  }
  return (
    <section className={styles.section}>
      <div className={styles.head}>
        <h2 className={styles.title}>이 채널의 동영상</h2>
        <button className={styles.refresh} type="button" aria-label="새로고침" onClick={() => void query.refetch()}>
          <RefreshIcon className={styles.refreshIcon} />
        </button>
      </div>
      {query.isPending && <p>불러오는 중입니다</p>}
      {query.isSuccess && !videos.length && <p>아직 동영상이 없습니다</p>}
      <ul className={styles.grid}>
        {videos.slice(0, limit).map((video) => (
          <li key={video.id}>
            <Link to={`/videos/${video.id}`}><VideoCard video={video} /></Link>
          </li>
        ))}
      </ul>
      {query.isError ? (
        <div role="alert">
          {errorMessage(query.error)}
          <button type="button" className={styles.moreButton}
            onClick={() => void (query.isFetchNextPageError ? query.fetchNextPage() : query.refetch())}>
            다시 시도
          </button>
        </div>
      ) : (videos.length > limit || query.hasNextPage) && (
        <div className={styles.more}>
          <button className={styles.moreButton} type="button" disabled={query.isFetching} onClick={more}>
            {limit === 8 ? '전체보기' : '더보기'}
            <ChevronDownIcon className={styles.moreIcon} />
          </button>
        </div>
      )}
    </section>
  )
}

export default ChannelVideos
