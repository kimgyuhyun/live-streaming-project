import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect, useId, useRef, useState, type FormEvent } from 'react'
import { Link, useNavigate } from 'react-router'
import { logout } from '../api/auth.ts'
import { fetchMe } from '../api/members.ts'
import { isValidSearchQuery, SEARCH_QUERY_GUIDANCE } from '../api/search.ts'
import tip from '../styles/tooltip.module.css'
import styles from './Header.module.css'
import NotificationBell from './NotificationBell.tsx'
import ProfileImage from './ProfileImage.tsx'
import { useStudioEntry } from './useStudioEntry.tsx'
import {
  KeyIcon,
  MenuIcon,
  SearchIcon,
  SunIcon,
  VideoIcon,
  WalletIcon,
} from './icons.tsx'

type Props = {
  // 사이드바가 펼쳐져(좁은 화면에서는 열려) 있는지. ☰의 안내 문구를 바꾼다
  menuExpanded: boolean
  onMenuClick: () => void
}

function Header({ menuExpanded, onMenuClick }: Props) {
  const queryClient = useQueryClient()
  // 401이면 비로그인으로 본다. 다시 시도해도 결과가 같다
  const me = useQuery({ queryKey: ['me'], queryFn: fetchMe, retry: false })
  const [menuOpen, setMenuOpen] = useState(false)
  const [searchOpen, setSearchOpen] = useState(false)
  const [invalidSearch, setInvalidSearch] = useState(false)
  const searchInput = useRef<HTMLInputElement>(null)
  const searchFormId = useId()
  const searchErrorId = useId()
  const navigate = useNavigate()
  const { enterStudio, termsModal } = useStudioEntry()
  // 운영자에게도 보인다. 개발 편의상 운영자도 스튜디오를 스트리머와 똑같이 쓴다
  const canStream = me.data?.role === 'STREAMER' || me.data?.role === 'OPERATOR'
  const profileRef = useRef<HTMLDivElement>(null)

  const logoutMutation = useMutation({
    mutationFn: logout,
    // 오프라인이면 다시 연결될 때까지 멈춰 있지 않고 바로 실패한다
    networkMode: 'always',
    onSuccess: () => {
      setMenuOpen(false)
      // 나간 회원의 조회 값이 다음에 로그인한 회원에게 보이지 않게 비운다.
      // 채널 정보는 누구에게나 같은 공개 값이라 남긴다. 비우면 보던 방송과 채팅이 처음부터 다시 연결된다
      queryClient.resetQueries({ predicate: (query) => query.queryKey[0] !== 'channel' })
    },
  })

  // 프로필 메뉴 밖을 누르면 닫는다
  useEffect(() => {
    if (!menuOpen) return
    function closeOnOutside(e: MouseEvent) {
      if (!profileRef.current?.contains(e.target as Node)) setMenuOpen(false)
    }
    document.addEventListener('mousedown', closeOnOutside)
    return () => document.removeEventListener('mousedown', closeOnOutside)
  }, [menuOpen])

  useEffect(() => {
    if (searchOpen) searchInput.current?.focus()
  }, [searchOpen])

  function handleSearch(e: FormEvent) {
    e.preventDefault()
    const q = searchInput.current?.value.trim() ?? ''
    if (!isValidSearchQuery(q)) {
      setInvalidSearch(true)
      return
    }

    setInvalidSearch(false)
    setSearchOpen(false)
    void navigate(`/search?${new URLSearchParams({ q })}`)
  }

  return (
    <header className={styles.header}>
      <div className={styles.left}>
        <button
          className={`${styles.iconButton} ${tip.tooltip} ${tip.alignStart}`}
          type="button"
          aria-label={menuExpanded ? '메뉴 접기' : '메뉴 펼치기'}
          data-tooltip={menuExpanded ? '메뉴 접기' : '메뉴 펼치기'}
          aria-expanded={menuExpanded}
          onClick={onMenuClick}
        >
          <MenuIcon className={styles.icon} />
        </button>
        <Link className={styles.logo} to="/">
          조타
        </Link>
      </div>

      <form
        id={searchFormId}
        className={`${styles.search} ${searchOpen ? styles.searchOpen : ''}`}
        role="search"
        onSubmit={handleSearch}
      >
        <input
          ref={searchInput}
          className={styles.searchInput}
          type="search"
          placeholder="방송·채널 검색"
          aria-label="검색"
          aria-invalid={invalidSearch}
          aria-describedby={invalidSearch ? searchErrorId : undefined}
          onChange={() => setInvalidSearch(false)}
        />
        <button className={styles.searchButton} type="submit" aria-label="검색">
          <SearchIcon className={styles.icon} />
        </button>
        {invalidSearch && <p id={searchErrorId} className={styles.searchError} role="alert">{SEARCH_QUERY_GUIDANCE}</p>}
      </form>

      <div className={styles.right}>
        <button
          className={`${styles.iconButton} ${styles.searchToggle}`}
          type="button"
          aria-label={searchOpen ? '검색창 닫기' : '검색창 열기'}
          aria-expanded={searchOpen}
          aria-controls={searchFormId}
          onClick={() => {
            setSearchOpen((open) => !open)
            setInvalidSearch(false)
          }}
        >
          <SearchIcon className={styles.icon} />
        </button>
        {me.data ? (
          <>
            {/* 운영자에게도 보인다. 개발 편의상 운영자도 스튜디오를 스트리머와 똑같이 쓴다 */}
            {canStream && (
              // 약관에 동의하지 않았으면 이 화면에 동의 팝업을 띄운다(#35)
              <button className={styles.pillButton} type="button" onClick={enterStudio}>
                <VideoIcon className={styles.pillIcon} />
                스튜디오
              </button>
            )}
            {termsModal}
            {/* 별풍선·치즈 같은 후원 재화 이름을 정하기 전이라 "포인트"로 둔다 */}
            <Link className={`${styles.iconButton} ${styles.wide}`} to="/me/points" aria-label="내 포인트">
              <WalletIcon className={styles.icon} />
            </Link>
            <NotificationBell memberId={me.data.id} />
            <button className={`${styles.iconButton} ${styles.wide}`} type="button" aria-label="키">
              <KeyIcon className={styles.icon} />
            </button>
            <button className={`${styles.iconButton} ${styles.wide}`} type="button" aria-label="화면 테마">
              <SunIcon className={styles.icon} />
            </button>
            <div className={styles.profile} ref={profileRef}>
              <button
                className={styles.avatar}
                type="button"
                aria-label="내 메뉴"
                aria-expanded={menuOpen}
                onClick={() => {
                  // 메뉴를 다시 열 때 지난 실패 문구를 지운다. 진행 중인 요청은 건드리지 않는다
                  if (logoutMutation.isError) logoutMutation.reset()
                  setMenuOpen((open) => !open)
                }}
              >
                <ProfileImage image={me.data.profileImage} iconClassName={styles.icon} photoClassName={styles.avatarPhoto} />
              </button>
              {menuOpen && (
                <div className={styles.menu}>
                  <p className={styles.menuName}>{me.data.nickname}</p>
                  {/* 헤더의 스튜디오 버튼과 같다. 좁은 화면에서도 메뉴로 들어갈 수 있다 */}
                  {canStream && (
                    <button
                      className={styles.menuItem}
                      type="button"
                      onClick={() => {
                        setMenuOpen(false)
                        enterStudio()
                      }}
                    >
                      스튜디오
                    </button>
                  )}
                  <Link className={styles.menuItem} to="/me" onClick={() => setMenuOpen(false)}>
                    내 채널
                  </Link>
                  <button
                    className={styles.menuItem}
                    type="button"
                    onClick={() => logoutMutation.mutate()}
                    disabled={logoutMutation.isPending}
                  >
                    로그아웃
                  </button>
                  {logoutMutation.isError && (
                    <p className={styles.menuError} role="alert">로그아웃하지 못했습니다. 잠시 후 다시 시도해 주세요</p>
                  )}
                </div>
              )}
            </div>
          </>
        ) : (
          <>
            <button className={`${styles.iconButton} ${styles.wide}`} type="button" aria-label="화면 테마">
              <SunIcon className={styles.icon} />
            </button>
            <Link className={styles.pillButton} to="/login">
              로그인
            </Link>
          </>
        )}
      </div>
    </header>
  )
}

export default Header
