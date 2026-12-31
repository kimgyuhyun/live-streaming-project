import { useInfiniteQuery, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState, useSyncExternalStore, type FormEvent, type ReactNode } from 'react'
import { useOutletContext } from 'react-router'
import { fetchMyChannel } from '../api/channels.ts'
import { errorMessage } from '../api/client.ts'
import { fetchFollowers } from '../api/follows.ts'
import type { MemberResponse } from '../api/members.ts'
import { SearchIcon, UsersIcon } from '../components/icons.tsx'
import { toDateInput } from './analyticsRange.ts'
import { EmptyTable } from './StudioAnalytics.tsx'
import styles from './StudioViewers.module.css'

const COLUMNS = ['닉네임', '팔로우 등록일', '기간']
const DAY_MS = 24 * 60 * 60 * 1000

function followersKey(memberId: number, nickname: string) {
  return ['studio-followers', memberId, nickname]
}

function subscribeToBrowserDay(onChange: () => void) {
  window.addEventListener('focus', onChange)
  return () => window.removeEventListener('focus', onChange)
}

// 브라우저의 달력 날짜를 UTC 자정에 놓아 일광 절약 시간제와 관계없이 날짜 차이를 센다.
function browserDay() {
  return Date.parse(toDateInput(new Date()))
}

function StudioFollowersPage() {
  const { id: memberId } = useOutletContext<MemberResponse>()
  const queryClient = useQueryClient()
  const channel = useQuery({ queryKey: ['myChannel', memberId], queryFn: fetchMyChannel })
  const [keyword, setKeyword] = useState('')
  const [nickname, setNickname] = useState('')
  const followers = useInfiniteQuery({
    queryKey: followersKey(memberId, nickname),
    queryFn: ({ pageParam, signal }) => fetchFollowers(pageParam, nickname, signal, memberId),
    initialPageParam: 0,
    getNextPageParam: (page, _pages, offset) => page.hasMore ? offset + page.items.length : undefined,
    enabled: channel.data !== undefined,
    retry: false,
  })
  const today = useSyncExternalStore(subscribeToBrowserDay, browserDay)

  if (channel.isPending) return null
  // 다시 조회하다 실패하면 받아 둔 값으로 계속 보인다
  if (!channel.data) return <p role="alert">{errorMessage(channel.error)}</p>

  const { followerCount } = channel.data
  const rows = (followers.data?.pages.flatMap((page) => page.items) ?? []).map((item, index) => {
    const date = toDateInput(new Date(item.followedAt))
    const days = (today - Date.parse(date)) / DAY_MS + 1
    return { id: index, cells: [item.nickname, date.replaceAll('-', '.'), `${days}일`] }
  })

  let emptyText: ReactNode = nickname ? '검색 결과가 없습니다.' : '아직은 고요합니다..'
  if (followers.isPending) emptyText = <span role="status">팔로워 목록을 불러오는 중입니다.</span>
  if (followers.isError) emptyText = <span role="alert">{errorMessage(followers.error)}</span>

  function handleSearch(e: FormEvent) {
    e.preventDefault()
    const query = keyword.trim()
    void queryClient.resetQueries({ queryKey: followersKey(memberId, query), exact: true })
    setNickname(query)
  }

  return (
    <div className={styles.page}>
      <h1 className={styles.title}>팔로워</h1>
      <div className={styles.card}>
        <p className={styles.summary}>
          <UsersIcon className={styles.summaryIcon} />
          내 채널 팔로워
          <span className={styles.summarySlash}>/</span>
          <span className={styles.summaryCount}>{followerCount.toLocaleString()}</span>
        </p>
        <form className={styles.search} role="search" onSubmit={handleSearch}>
          <div className={styles.searchField}>
            <SearchIcon className={styles.searchIcon} />
            <input
              className={styles.searchInput}
              aria-label="팔로워 닉네임"
              placeholder="닉네임을 입력해 주세요."
              value={keyword}
              onChange={(e) => setKeyword(e.target.value)}
            />
          </div>
          <button className={styles.secondaryButton} type="submit">
            검색
          </button>
        </form>
        <EmptyTable label="팔로워 목록" columns={COLUMNS} rows={rows} emptyText={emptyText} />
        {followers.isFetchNextPageError && <p role="alert">{errorMessage(followers.error)}</p>}
        {followers.hasNextPage && (
          <button
            className={styles.secondaryButton}
            type="button"
            disabled={followers.isFetching}
            onClick={() => followers.fetchNextPage({ cancelRefetch: false })}
          >
            더 보기
          </button>
        )}
      </div>
    </div>
  )
}

export default StudioFollowersPage
