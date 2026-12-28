import { useInfiniteQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { fetchChannelVideos, type VideoPage, type VideoSort } from '../api/videos.ts'
import { errorMessage } from '../api/client.ts'
import styles from './ChannelVideos.module.css'
import { ChevronDownIcon, RefreshIcon } from './icons.tsx'
import VideoCard from './VideoCard.tsx'

export function VideoOrder({ sort, onChange }: { sort: VideoSort; onChange: (sort: VideoSort) => void }) {
  return (
    <div className={styles.sort}>
      {(['latest', 'popular'] as const).map((value) => (
        <button key={value} type="button" aria-pressed={sort === value}
          className={`${styles.sortButton} ${sort === value ? styles.sortActive : ''}`}
          onClick={() => onChange(value)}>
          {value === 'latest' ? '최신순' : '인기순'}
        </button>
      ))}
    </div>
  )
}

interface VideoListProps {
  queryKey: readonly unknown[]
  fetchPage: (offset: number) => Promise<VideoPage>
  preview?: number
  compact?: boolean
}

export function VideoList({ queryKey, fetchPage, preview, compact }: VideoListProps) {
  const [limit, setLimit] = useState(compact ? 4 : Infinity)
  const query = useInfiniteQuery({
    queryKey,
    initialPageParam: 0,
    queryFn: ({ pageParam }) => fetchPage(pageParam),
    getNextPageParam: (last, pages) => last.hasMore ? pages.length * 20 : undefined,
    retry: false,
  })
  const items = query.data?.pages.flatMap((page) => page.items) ?? []
  const videos = [...new Map(items.map((video) => [video.id, video])).values()]
  const more = () => {
    if (limit === 4) setLimit(8)
    else if (limit === 8) setLimit(Infinity)
    else void query.fetchNextPage()
  }
  return (
    <div className={styles.list}>
      {query.isPending && <p>불러오는 중입니다</p>}
      {query.isSuccess && !videos.length && <p>아직 동영상이 없습니다</p>}
      <ul className={styles.grid}>
        {videos.slice(0, preview ?? limit).map((video) => (
          <li key={video.id}>
            <Link to={`/videos/${video.id}`}>
              <VideoCard video={video} channelName={compact ? undefined : video.channel.name} />
            </Link>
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
      ) : !preview && (videos.length > limit || query.hasNextPage) && (
        <div className={styles.more}>
          <button className={styles.moreButton} type="button" disabled={query.isFetching} onClick={more}>
            {limit === 8 ? '전체보기' : '더보기'}
            <ChevronDownIcon className={styles.moreIcon} />
          </button>
        </div>
      )}
    </div>
  )
}

function ChannelVideos({ channelId }: { channelId: number }) {
  const [sort, setSort] = useState<VideoSort>('latest')
  const queryKey = ['channelVideos', channelId, sort]
  const client = useQueryClient()
  return (
    <section className={styles.section}>
      <div className={styles.head}>
        <h2 className={styles.title}>이 채널의 동영상</h2>
        <button className={styles.refresh} type="button" aria-label="새로고침"
          onClick={() => void client.invalidateQueries({ queryKey })}>
          <RefreshIcon className={styles.refreshIcon} />
        </button>
        <VideoOrder sort={sort} onChange={setSort} />
      </div>
      <VideoList key={channelId + sort} compact queryKey={queryKey}
        fetchPage={(offset) => fetchChannelVideos(channelId, offset, sort)} />
    </section>
  )
}

export default ChannelVideos
