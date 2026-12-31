import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { VideoList } from '../components/ChannelVideos.tsx'
import { fetchChannelVideos } from '../api/videos.ts'
import { fetchMyChannel } from '../api/channels.ts'
import { ApiError, errorMessage } from '../api/client.ts'
import { fetchMe } from '../api/members.ts'
import ChannelBanner from '../components/ChannelBanner.tsx'
import { BroadcastIcon, ChevronRightIcon, SettingsIcon, VideoIcon } from '../components/icons.tsx'
import ProfileImage from '../components/ProfileImage.tsx'
import { useStudioEntry } from '../components/useStudioEntry.tsx'
import { PostList } from './CommunityPage.tsx'
import styles from './MyChannelPage.module.css'

const TABS = ['홈', '동영상', '커뮤니티', '정보']

function termsNotAgreed(error: unknown): boolean {
  return error instanceof ApiError && (error.body as { code?: string } | null)?.code === 'STUDIO_TERMS_NOT_AGREED'
}

function MyChannelPage() {
  // RootLayout과 같은 쿼리를 쓴다. 401이면 비로그인으로 본다
  const me = useQuery({ queryKey: ['me'], queryFn: fetchMe, retry: false })
  // 헤더의 스튜디오 버튼과 같은 조건(운영자도 편의상 보인다)
  const canStream = me.data?.role === 'STREAMER' || me.data?.role === 'OPERATOR'
  // 팔로워 수. 채널이 없는 회원은 요청하지 않는다. 스튜디오 약관에 동의하지 않았으면 403이라 다시 시도하지 않고 숨긴다
  const channel = useQuery({
    queryKey: ['myChannel', me.data?.id],
    queryFn: fetchMyChannel,
    enabled: canStream,
    retry: false,
  })
  // ?tab=동영상처럼 들어오면 그 탭을 연 채로 시작한다(방송 화면의 "전체보기")
  const requestedTab = useSearchParams()[0].get('tab')
  const [tab, setTab] = useState(requestedTab && TABS.includes(requestedTab) ? requestedTab : TABS[0])
  // 약관에 동의하지 않았으면 이 화면에 동의 팝업을 띄운다(#35). 채널 관리도 스튜디오 API로 내 채널을 읽어서 같다
  const { enterAfterTerms, openTerms, termsModal } = useStudioEntry()

  const banner = channel.data?.images.banner
  // 배너가 없는 것을 확인했을 때만 권한다. 약관에 동의하기 전에는 채널을 읽을 수 없지만 올린 배너도 없다
  const suggestBanner = canStream && (channel.isSuccess ? !banner : termsNotAgreed(channel.error))

  if (me.isPending) return null
  // 다시 조회하다 실패하면 받아 둔 회원으로 계속 보인다
  if (!me.data) {
    return (
      <p>
        <Link to="/login">로그인</Link>이 필요합니다
      </p>
    )
  }

  return (
    <div className={styles.page}>
      <section className={styles.profile}>
        <ProfileImage
          image={me.data.profileImage}
          iconClassName={styles.avatar}
          photoClassName={`${styles.avatar} ${styles.avatarPhoto}`}
        />
        <div className={styles.identity}>
          <h1 className={styles.nickname}>{me.data.nickname}</h1>
          <p className={styles.meta}>
            {channel.isSuccess && (
              <>
                <span>팔로워 {channel.data.followerCount.toLocaleString('ko-KR')}명</span>
                <span aria-hidden="true">·</span>
              </>
            )}
            <Link className={styles.metaLink} to="/me/profile">
              프로필 보기
              <ChevronRightIcon className={styles.metaIcon} />
            </Link>
          </p>
        </div>
        {canStream && (
          <div className={styles.actions}>
            <button className={styles.pillButton} type="button" onClick={() => enterAfterTerms('/studio/broadcast/live')}>
              <VideoIcon className={styles.pillIcon} />
              방송하기
            </button>
            <button className={styles.pillButton} type="button" onClick={() => enterAfterTerms('/me/manage')}>
              <SettingsIcon className={styles.pillIcon} />
              채널 관리
            </button>
          </div>
        )}
        {termsModal}
      </section>

      <div className={styles.tabs} role="tablist">
        {TABS.map((name) => (
          <button
            key={name}
            className={`${styles.tab} ${name === tab ? styles.tabActive : ''}`}
            type="button"
            role="tab"
            aria-selected={name === tab}
            onClick={() => setTab(name)}
          >
            {name}
          </button>
        ))}
      </div>

      {tab === '커뮤니티' && me.data.role === 'STREAMER' ? (
        termsNotAgreed(channel.error) ? (
          <div>
            <p>커뮤니티 글을 관리하려면 스튜디오 약관에 동의해 주세요.</p>
            <button type="button" className={styles.pillButton}
              onClick={() => openTerms(() => void channel.refetch())}>약관 동의하기</button>
          </div>
        ) : channel.data ? (
          <PostList key={`${me.data.id}:${channel.data.id}`} channelId={channel.data.id} memberId={me.data.id} manage />
        ) : channel.isError ? (
          <div role="alert">
            {errorMessage(channel.error)}
            <button type="button" onClick={() => void channel.refetch()}>다시 시도</button>
          </div>
        ) : <p>불러오는 중입니다</p>
      ) : tab === '동영상' && channel.data ? (
        <VideoList queryKey={['myVideos', channel.data.id]}
          fetchPage={(offset) => fetchChannelVideos(channel.data!.id, offset, 'latest')} />
      ) : tab === '동영상' && channel.isPending && canStream ? (
        <p>불러오는 중입니다</p>
      ) : tab === '동영상' && channel.isError && !termsNotAgreed(channel.error) ? (
        <div role="alert">
          {errorMessage(channel.error)}
          <button type="button" disabled={channel.isFetching} onClick={() => void channel.refetch()}>다시 시도</button>
        </div>
      ) : tab === '동영상' ? (
        <p>아직 동영상이 없습니다</p>
      ) : (
        <div className={styles.empty}>
          <BroadcastIcon className={styles.emptyIcon} />
          <p className={styles.emptyTitle}>등록된 콘텐츠가 없습니다.</p>
          <p className={styles.emptyText}>언젠간 {me.data.nickname}님을 만날 수 있겠죠?</p>
        </div>
      )}

      {tab === '홈' && banner && (
        <div className={styles.bannerImage}>
          <ChannelBanner image={banner} />
        </div>
      )}
      {tab === '홈' && suggestBanner && (
        <div className={styles.banner}>
          <p>내 채널을 알리는 배너를 등록해보세요.</p>
          <button className={styles.bannerButton} type="button" onClick={() => enterAfterTerms('/me/manage')}>
            배너 설정하기
          </button>
        </div>
      )}
    </div>
  )
}

export default MyChannelPage
