import { useQuery } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router'
import { fetchMe } from '../api/members.ts'
// 둥근 버튼·아이콘 버튼·프로필 메뉴는 사이트 헤더와 모양이 같다
import common from './Header.module.css'
import { HelpIcon, MenuIcon, PlusIcon, UploadIcon, VideoIcon } from './icons.tsx'
import NotificationBell from './NotificationBell.tsx'
import ProfileImage from './ProfileImage.tsx'
import styles from './StudioHeader.module.css'

// 스튜디오 헤더. 도움말은 아직 기능이 없어 모양만 있다
function StudioHeader({ onMenuClick }: { onMenuClick: () => void }) {
  const me = useQuery({ queryKey: ['me'], queryFn: fetchMe, retry: false })
  const [openMenu, setOpenMenu] = useState<'create' | 'profile' | null>(null)
  const createRef = useRef<HTMLDivElement>(null)
  const profileRef = useRef<HTMLDivElement>(null)

  useEffect(() => {
    if (!openMenu) return
    const menu = openMenu === 'create' ? createRef.current : profileRef.current
    function closeOnOutside(e: MouseEvent) {
      if (!menu?.contains(e.target as Node)) setOpenMenu(null)
    }
    function closeOnEscape(e: KeyboardEvent) {
      if (e.key !== 'Escape') return
      setOpenMenu(null)
      menu?.querySelector('button')?.focus()
    }
    document.addEventListener('mousedown', closeOnOutside)
    document.addEventListener('keydown', closeOnEscape)
    return () => {
      document.removeEventListener('mousedown', closeOnOutside)
      document.removeEventListener('keydown', closeOnEscape)
    }
  }, [openMenu])

  return (
    <header className={styles.header}>
      <div className={styles.left}>
        <button className={common.iconButton} type="button" aria-label="메뉴" onClick={onMenuClick}>
          <MenuIcon className={common.icon} />
        </button>
        <Link className={styles.logo} to="/studio">
          조타 <span className={styles.studio}>STUDIO</span>
        </Link>
      </div>
      <div className={styles.right}>
        <div className={`${styles.create} ${styles.wide}`} ref={createRef}>
          <button
            className={common.pillButton}
            type="button"
            aria-expanded={openMenu === 'create'}
            onClick={() => setOpenMenu(openMenu === 'create' ? null : 'create')}
          >
            <PlusIcon className={common.pillIcon} />
            만들기
          </button>
          {openMenu === 'create' && (
            <nav className={styles.createMenu} aria-label="만들기">
              <Link to="/studio/broadcast/live" onClick={() => setOpenMenu(null)}>
                <VideoIcon className={common.pillIcon} />
                라이브 방송하기
              </Link>
              <Link to="/studio/content/videos?upload=1" onClick={() => setOpenMenu(null)}>
                <UploadIcon className={common.pillIcon} />
                동영상 업로드
              </Link>
            </nav>
          )}
        </div>
        <span className={`${styles.divider} ${styles.wide}`} aria-hidden="true" />
        <button className={common.iconButton} type="button" aria-label="도움말">
          <HelpIcon className={common.icon} />
        </button>
        {me.data && <NotificationBell memberId={me.data.id} />}
        {me.data && (
          <div className={common.profile} ref={profileRef}>
            <button
              className={common.avatar}
              type="button"
              aria-label="내 메뉴"
              aria-expanded={openMenu === 'profile'}
              onClick={() => setOpenMenu(openMenu === 'profile' ? null : 'profile')}
            >
              <ProfileImage image={me.data.profileImage} iconClassName={common.icon} photoClassName={common.avatarPhoto} />
            </button>
            {openMenu === 'profile' && (
              <div className={common.menu}>
                <p className={common.menuName}>{me.data.nickname}</p>
                <Link className={common.menuItem} to="/">
                  조타 홈
                </Link>
                <Link className={common.menuItem} to="/me">
                  내 채널
                </Link>
              </div>
            )}
          </div>
        )}
      </div>
    </header>
  )
}

export default StudioHeader
