import { useQuery } from '@tanstack/react-query'
import { useState, type ComponentType, type ReactNode } from 'react'
import { Link, NavLink } from 'react-router'
import { fetchFollowing } from '../api/follows.ts'
import { fetchMe } from '../api/members.ts'
import { SAMPLE_CATEGORIES } from '../pages/sampleHome.ts'
import { BroadcastIcon, ChevronDownIcon, GridIcon, HeartIcon, RefreshIcon, UserIcon } from './icons.tsx'
import styles from './Sidebar.module.css'

type Item = {
  label: string
  shortLabel: string
  Icon: ComponentType<{ className?: string }>
  to?: string
}

// 카테고리는 아직 기능이 없어 모양만 있다. 팔로잉은 비로그인이면 팔로잉 화면이 로그인 화면으로 보낸다(#38)
const ITEMS: Item[] = [
  { label: '전체 방송', shortLabel: '방송', Icon: BroadcastIcon, to: '/lives' },
  { label: '카테고리', shortLabel: '카테고리', Icon: GridIcon },
  { label: '팔로잉', shortLabel: '팔로잉', Icon: HeartIcon, to: '/following' },
]

type Props = {
  // 1024 이상에서 접힘
  collapsed: boolean
  // 1024 미만에서 열림
  open: boolean
  onClose: () => void
}

function Sidebar({ collapsed, open, onClose }: Props) {
  const className = [styles.sidebar, collapsed && styles.collapsed, open && styles.open].filter(Boolean).join(' ')

  return (
    <>
      {open && <button className={styles.backdrop} type="button" aria-label="메뉴 닫기" onClick={onClose} />}
      <aside className={className} aria-label="사이드 메뉴">
        <nav className={styles.list}>
          {ITEMS.map(({ label, shortLabel, Icon, to }) => {
            const content = (
              <>
                <Icon className={styles.icon} />
                <span className={styles.label}>{label}</span>
                <span className={styles.shortLabel}>{shortLabel}</span>
              </>
            )
            return to ? (
              <NavLink
                key={label}
                to={to}
                end
                className={({ isActive }) => `${styles.item} ${isActive ? styles.active : ''}`}
                onClick={onClose}
              >
                {content}
              </NavLink>
            ) : (
              <button key={label} className={styles.item} type="button">
                {content}
              </button>
            )
          })}
        </nav>
        <FollowingChannels onNavigate={onClose} />
        <PopularCategories />
      </aside>
    </>
  )
}

// 칸 제목 줄: 제목 | 새로고침 · 접기/펼치기
function SectionHead({
  title,
  folded,
  onToggle,
  onRefresh,
}: {
  title: string
  folded: boolean
  onToggle: () => void
  onRefresh?: () => void
}) {
  return (
    <div className={styles.sectionHead}>
      <h2 className={styles.sectionTitle}>{title}</h2>
      <button className={styles.headButton} type="button" aria-label={`${title} 새로고침`} onClick={onRefresh}>
        <RefreshIcon className={styles.headIcon} />
      </button>
      <button
        className={styles.headButton}
        type="button"
        aria-label={folded ? `${title} 펼치기` : `${title} 접기`}
        aria-expanded={!folded}
        onClick={onToggle}
      >
        <ChevronDownIcon className={`${styles.headIcon} ${folded ? '' : styles.flipped}`} />
      </button>
    </div>
  )
}

function Section({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section className={styles.section} aria-label={title}>
      {children}
    </section>
  )
}

// 팔로잉 채널: 로그인했을 때만. 서버가 방송 중 먼저, 최근 팔로우 순으로 준 첫 20개(#38)를 그대로 보인다.
// 방송 중이면 이름 아래 방송 제목, 오른쪽 빨간 점
function FollowingChannels({ onNavigate }: { onNavigate: () => void }) {
  const [folded, setFolded] = useState(false)
  const me = useQuery({ queryKey: ['me'], queryFn: fetchMe, retry: false })
  const memberId = me.data?.id
  const following = useQuery({
    queryKey: ['following', 'sidebar', memberId],
    queryFn: () => fetchFollowing(0),
    enabled: memberId !== undefined,
    retry: false,
  })

  if (memberId === undefined) return null

  return (
    <Section title="팔로잉 채널">
      <SectionHead
        title="팔로잉 채널"
        folded={folded}
        onToggle={() => setFolded((value) => !value)}
        onRefresh={() => following.refetch()}
      />
      {!folded &&
        following.isSuccess &&
        (following.data.items.length > 0 ? (
          <ul className={styles.rows}>
            {following.data.items.map((channel) => (
              <li key={channel.channelId}>
                <Link className={styles.row} to={`/channels/${channel.channelId}`} onClick={onNavigate}>
                  <span className={`${styles.avatar} ${channel.live ? styles.avatarLive : ''}`}>
                    <UserIcon className={styles.avatarIcon} />
                  </span>
                  <span className={styles.rowText}>
                    <span className={styles.rowName}>{channel.name}</span>
                    {channel.live && <span className={styles.rowSub}>{channel.title}</span>}
                  </span>
                  {channel.live && <span className={styles.liveDot} aria-label="방송 중" />}
                </Link>
              </li>
            ))}
          </ul>
        ) : (
          <p className={styles.empty}>팔로우한 채널이 없습니다</p>
        ))}
    </Section>
  )
}

// 처음 보이는 카테고리 수. 더보기를 누르면 전부 보인다
const CATEGORIES_FIRST = 3

// 인기 카테고리: 카테고리별 시청자 수·방송 수 API가 아직 없어 예시 데이터(sampleHome.ts)를 시청자 많은 순으로 보인다.
// 카테고리 화면이 아직 없어 줄은 눌리지 않고, 새로고침은 모양만 있다
function PopularCategories() {
  const [folded, setFolded] = useState(false)
  const [expanded, setExpanded] = useState(false)
  const sorted = [...SAMPLE_CATEGORIES].sort((a, b) => b.viewers - a.viewers)
  const shown = expanded ? sorted : sorted.slice(0, CATEGORIES_FIRST)

  return (
    <Section title="인기 카테고리">
      <SectionHead title="인기 카테고리" folded={folded} onToggle={() => setFolded((value) => !value)} />
      {!folded && (
        <>
          <ul className={styles.rows}>
            {shown.map((category) => (
              <li key={category.name} className={styles.row}>
                <span className={styles.poster}>
                  <GridIcon className={styles.avatarIcon} />
                </span>
                <span className={styles.rowText}>
                  <span className={styles.rowName}>{category.name}</span>
                  <span className={styles.rowSub}>{category.liveCount.toLocaleString('ko-KR')}개 방송</span>
                </span>
                <span className={styles.viewers}>
                  <span className={styles.liveDot} aria-hidden="true" />
                  {category.viewers.toLocaleString('ko-KR')}
                </span>
              </li>
            ))}
          </ul>
          {!expanded && sorted.length > CATEGORIES_FIRST && (
            <div className={styles.moreWrap}>
              <button className={styles.more} type="button" onClick={() => setExpanded(true)}>
                더보기
                <ChevronDownIcon className={styles.moreIcon} />
              </button>
            </div>
          )}
        </>
      )}
    </Section>
  )
}

export default Sidebar
