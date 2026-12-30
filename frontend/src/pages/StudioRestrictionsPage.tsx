import { useInfiniteQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { useState, type FormEvent, type ReactNode } from 'react'
import { useOutletContext } from 'react-router'
import { fetchChatRestrictions, releaseMember, restrictMember, type RestrictionDuration } from '../api/chatRestrictions.ts'
import { errorMessage } from '../api/client.ts'
import type { MemberResponse } from '../api/members.ts'
import { SearchIcon } from '../components/icons.tsx'
import { RESTRICTION_DURATIONS } from '../components/restrictionDurations.ts'
import form from '../styles/form.module.css'
import { toDateInput } from './analyticsRange.ts'
import { EmptyTable } from './StudioAnalytics.tsx'
import styles from './StudioViewers.module.css'

const COLUMNS = ['활동 제한', '등록일', '제한기간', '제한사유', '액션']

function restrictionsKey(memberId: number, nickname: string) {
  return ['studio-restrictions', memberId, nickname]
}

function dateText(date: Date) {
  return toDateInput(date).replaceAll('-', '.')
}

function periodText(expiresAt: string | null) {
  if (expiresAt === null) return '영구'
  const end = new Date(expiresAt)
  const [hour, minute] = [end.getHours(), end.getMinutes()].map((part) => String(part).padStart(2, '0'))
  return `${dateText(end)} ${hour}:${minute}까지`
}

// 스튜디오 > 시청자 관리 > 활동 제한. 닉네임으로 막고, 막힌 회원을 찾아 푼다
function StudioRestrictionsPage() {
  const { id: memberId } = useOutletContext<MemberResponse>()
  const queryClient = useQueryClient()
  const [keyword, setKeyword] = useState('')
  const [nickname, setNickname] = useState('')
  const restrictions = useInfiniteQuery({
    queryKey: restrictionsKey(memberId, nickname),
    queryFn: ({ pageParam, signal }) => fetchChatRestrictions(pageParam, nickname, signal, memberId),
    initialPageParam: 0,
    getNextPageParam: (page, _pages, offset) => page.hasMore ? offset + page.items.length : undefined,
    retry: false,
  })
  const release = useMutation({
    mutationFn: (restrictedId: number) => releaseMember(restrictedId),
    // 목록에서 빠질 때까지 버튼을 막아 둔다
    onSuccess: () => refetchRestrictions(),
  })

  function refetchRestrictions() {
    return queryClient.invalidateQueries({ queryKey: ['studio-restrictions', memberId] })
  }

  // 검색 중이면 새로 막은 회원이 걸러져 안 보일 수 있어 검색을 비운다
  function handleAdded() {
    setKeyword('')
    setNickname('')
    void refetchRestrictions()
  }

  function handleSearch(e: FormEvent) {
    e.preventDefault()
    const query = keyword.trim()
    void queryClient.resetQueries({ queryKey: restrictionsKey(memberId, query), exact: true })
    setNickname(query)
  }

  const rows = (restrictions.data?.pages.flatMap((page) => page.items) ?? []).map((item) => ({
    id: item.memberId,
    cells: [
      item.nickname,
      dateText(new Date(item.restrictedAt)),
      periodText(item.expiresAt),
      item.reason,
      <button
        key="release"
        className={styles.secondaryButton}
        type="button"
        disabled={release.isPending}
        onClick={() => release.mutate(item.memberId)}
      >
        해제
      </button>,
    ],
  }))

  let emptyText: ReactNode = nickname ? '검색 결과가 없습니다.' : '등록된 사용자가 없습니다.'
  if (restrictions.isPending) emptyText = <span role="status">활동 제한 목록을 불러오는 중입니다.</span>
  if (restrictions.isError) emptyText = <span role="alert">{errorMessage(restrictions.error)}</span>

  return (
    <div className={styles.page}>
      <h1 className={styles.title}>활동 제한</h1>
      <AddRestriction onAdded={handleAdded} />
      <section className={styles.card} aria-label="활동 제한 목록">
        <div className={styles.listHead}>
          <h2 className={styles.listTitle}>활동 제한 목록</h2>
          <form className={styles.search} role="search" onSubmit={handleSearch}>
            <div className={styles.searchField}>
              <SearchIcon className={styles.searchIcon} />
              <input
                className={styles.searchInput}
                aria-label="활동 제한 닉네임"
                placeholder="닉네임을 입력해 주세요."
                value={keyword}
                onChange={(e) => setKeyword(e.target.value)}
              />
            </div>
            <button className={styles.primaryButton} type="submit">
              검색
            </button>
          </form>
        </div>
        {release.isError && <p className={form.error} role="alert">{errorMessage(release.error)}</p>}
        <EmptyTable label="활동 제한 목록" columns={COLUMNS} rows={rows} emptyText={emptyText} />
        {restrictions.isError && rows.length > 0 && <p role="alert">{errorMessage(restrictions.error)}</p>}
        {restrictions.hasNextPage && (
          <button
            className={styles.secondaryButton}
            type="button"
            disabled={restrictions.isFetching}
            onClick={() => restrictions.fetchNextPage({ cancelRefetch: false })}
          >
            더 보기
          </button>
        )}
      </section>
    </div>
  )
}

function AddRestriction({ onAdded }: { onAdded: () => void }) {
  const [nickname, setNickname] = useState('')
  const [duration, setDuration] = useState<RestrictionDuration>('TEN_MINUTES')
  const [reason, setReason] = useState('')
  const restrict = useMutation({
    mutationFn: () => restrictMember({ nickname: nickname.trim(), duration, reason }),
    onSuccess: () => {
      setNickname('')
      setReason('')
      onAdded()
    },
  })

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    restrict.mutate()
  }

  return (
    <form className={styles.card} onSubmit={handleSubmit}>
      <div className={styles.addRow}>
        <label className={styles.addLabel} htmlFor="restriction-nickname">활동 제한 추가</label>
        <div className={styles.addControl}>
          <input
            id="restriction-nickname"
            className={styles.addInput}
            placeholder="닉네임을 입력해주세요."
            value={nickname}
            onChange={(e) => setNickname(e.target.value)}
          />
          <ul className={styles.notes}>
            <li>등록된 사용자는 내 채널 활동이 제한됩니다.</li>
            <li>지난 다시보기의 채팅과 후원 알림은 가려지며 되돌릴 수 없습니다</li>
            <li>댓글 작성과 수정이 제한됩니다. 기존 댓글은 남습니다</li>
            <li>커뮤니티 게시글에 새로 좋아요를 누를 수 없습니다</li>
          </ul>
        </div>
      </div>
      <div className={styles.addRow}>
        <label className={styles.addLabel} htmlFor="restriction-duration">제한 기간</label>
        <select
          id="restriction-duration"
          className={styles.addInput}
          value={duration}
          onChange={(e) => setDuration(e.target.value as RestrictionDuration)}
        >
          {RESTRICTION_DURATIONS.map(({ value, label }) => <option key={value} value={value}>{label}</option>)}
        </select>
      </div>
      <div className={styles.addRow}>
        <label className={styles.addLabel} htmlFor="restriction-reason">사유</label>
        <div className={styles.addInline}>
          <input
            id="restriction-reason"
            className={styles.addInput}
            value={reason}
            onChange={(e) => setReason(e.target.value)}
          />
          <button
            className={styles.secondaryButton}
            type="submit"
            disabled={nickname.trim() === '' || restrict.isPending}
          >
            추가
          </button>
        </div>
      </div>
      {restrict.isError && <p className={form.error} role="alert">{errorMessage(restrict.error)}</p>}
    </form>
  )
}

export default StudioRestrictionsPage
