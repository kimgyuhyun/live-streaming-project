import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useCallback, useEffect, useState } from 'react'
import { Link, useOutletContext, useParams } from 'react-router'
import { fetchChannel, type ChannelResponse } from '../api/channels.ts'
import { ApiError, errorMessage } from '../api/client.ts'
import ChannelVideos from '../components/ChannelVideos.tsx'
import ChatPanel from '../components/ChatPanel.tsx'
import type { LayoutContext } from '../layouts/RootLayout.tsx'
import ChannelBanner from '../components/ChannelBanner.tsx'
import { MoreHorizontalIcon } from '../components/icons.tsx'
import ProfileImage from '../components/ProfileImage.tsx'
import { pollInterval, RETURN_WAIT_MS, useBroadcastView, viewerCountLabel } from './broadcastView.ts'
import styles from './ChannelPage.module.css'
import FollowButton from './FollowButton.tsx'
import { ChatOpenButtons, PlayerArea } from './LivePlayer.tsx'

// 두 집계와 채널 캐시 갱신을 기다렸다가 10초 안에 한 번 더 읽는다.
const VIEWER_REFRESH_DELAY_MS = 9000

function linkHostname(link: string): string {
  let hostname: string
  try {
    hostname = new URL(link).hostname
  } catch {
    // 주소 형식 검사를 통과했어도 브라우저가 호스트를 해석하지 못할 수 있다.
    hostname = link.split(/[/?#]/, 3)[2]
  }
  return hostname.replace(/^www\.(?=.)/, '')
}

// 더 보기는 아직 기능이 없어 모양만 있다. 팔로우는 FollowButton(#37)
function ChannelPage() {
  const channelId = Number(useParams().channelId)
  const queryClient = useQueryClient()
  // 방금 끝난 방송이 다시 켜지기를 기다리는 중
  const [awaitingReturn, setAwaitingReturn] = useState(false)
  const channel = useQuery({
    queryKey: ['channel', channelId],
    queryFn: () => fetchChannel(channelId),
    // 없는 채널은 다시 불러도 없다
    retry: false,
    // 방송 중이면 다시 물어 방송이 끝나면 종료 문구로, 끝난 직후면 다시 켜졌을 때 영상으로 바꾼다
    refetchInterval: (query) => pollInterval(query.state.data?.live, awaitingReturn),
  })
  const { refetch } = channel
  const [playbackChanges, setPlaybackChanges] = useState(0)
  const onPlaybackChange = useCallback(() => setPlaybackChanges((changes) => changes + 1), [])

  useEffect(() => {
    const timer = window.setTimeout(() => {
      if (queryClient.getQueryData<ChannelResponse>(['channel', channelId])?.live) void refetch()
    }, VIEWER_REFRESH_DELAY_MS)
    return () => window.clearTimeout(timer)
  }, [channelId, playbackChanges, queryClient, refetch])

  const view = useBroadcastView(channel.data?.live, channelId)
  const [seenEnded, setSeenEnded] = useState(false)
  const ended = view === 'ended'
  if (ended !== seenEnded) {
    setSeenEnded(ended)
    setAwaitingReturn(ended)
  }
  useEffect(() => {
    if (!awaitingReturn) return
    const timer = window.setTimeout(() => setAwaitingReturn(false), RETURN_WAIT_MS)
    return () => window.clearTimeout(timer)
  }, [awaitingReturn])

  const [chatOpen, setChatOpen] = useState(true)
  // 넓은 화면은 RootLayout이 갖고 있다(사이드바를 숨긴다). 레이아웃 없이 그릴 때(테스트)는 없다
  const layout = useOutletContext<LayoutContext | undefined>()
  const setTheater = layout?.setTheater
  // 방송 화면을 떠나면 다른 화면에 사이드바가 돌아오게 끈다
  useEffect(() => () => setTheater?.(false), [setTheater])

  if (channel.isPending) return null
  // 폴링 한 번 실패로 보던 영상을 지우지 않는다. 받은 채널이 있으면 그것으로 계속 그린다
  if (channel.isError && channel.data === undefined) {
    const notFound = channel.error instanceof ApiError && channel.error.status === 404
    // 그 밖의 오류는 본문의 message(nginx 요청 수 제한 429 등, #31). 본문이 없으면 errorMessage가 일반 문구를 준다
    return <p>{notFound ? '채널을 찾을 수 없습니다' : errorMessage(channel.error)}</p>
  }
  const viewerLabel = viewerCountLabel(channel.data.live, channel.data.viewerCount)

  return (
    <div className={styles.watch}>
      <section className={styles.main}>
        {view && (
          <PlayerArea
            view={view}
            channelId={channelId}
            overlay={
              !chatOpen && (
                <ChatOpenButtons
                  key={channelId}
                  channelId={channelId}
                  live={channel.data.live}
                  onOpenChat={() => setChatOpen(true)}
                />
              )
            }
            theater={layout?.theater}
            onToggleTheater={layout && (() => layout.setTheater(!layout.theater))}
            onPlaybackChange={onPlaybackChange}
          />
        )}
        <div className={styles.info}>
          {/* 방송 중이면 지금 방송의, 아니면 다음 방송의 제목. 텍스트로 넣어 React가 이스케이프한다 */}
          <div className={styles.titleRow}>
            <h1 className={styles.title}>{channel.data.title}</h1>
            {channel.data.category && <span className={styles.tag}>{channel.data.category.name}</span>}
          </div>
          {channel.data.tags?.length > 0 && (
            <ul className={styles.tagList} aria-label="방송 태그">
              {channel.data.tags.map((tag) => <li className={styles.tag} key={tag}>{tag}</li>)}
            </ul>
          )}
          <p className={styles.meta}>
            <span className={styles.channelName}>{channel.data.name}</span>
            {/* 운영자가 붙인 데모 표시(확정 사양 10절). 방송 중이든 아니든 보인다 */}
            {channel.data.demo && <span className={styles.tag}>데모 채널</span>}
            {/* 채널 조회 응답의 현재 시청자 수를 표시한다. */}
            {viewerLabel && <span>{viewerLabel}</span>}
          </p>
          <div className={styles.streamer}>
            <ProfileImage
              image={channel.data.images.profile}
              iconClassName={styles.avatar}
              photoClassName={`${styles.avatar} ${styles.avatarPhoto}`}
            />
            <div className={styles.streamerText}>
              <p className={styles.streamerName}>{channel.data.name}</p>
              <p className={styles.followers}>팔로워 {channel.data.followerCount}명</p>
            </div>
            <div className={styles.actions}>
              <FollowButton channelId={channelId} channelName={channel.data.name} />
              <button className={`${styles.button} ${styles.round}`} type="button" aria-label="더 보기">
                <MoreHorizontalIcon className={styles.buttonIcon} />
              </button>
            </div>
          </div>
          {channel.data.description && <p className={styles.description}>{channel.data.description}</p>}
          {channel.data.links.length > 0 && (
            <ul className={styles.socialLinks} aria-label="소셜 링크">
              {channel.data.links.map((link, index) => (
                <li key={`${index}:${link}`}>
                  <a href={link} target="_blank" rel="noopener noreferrer">{linkHostname(link)}</a>
                </li>
              ))}
            </ul>
          )}
          {channel.data.images.banner && (
            <div className={styles.banner}>
              <ChannelBanner image={channel.data.images.banner} />
            </div>
          )}
        </div>
        <Link className={styles.community} to={`/channels/${channelId}/community`}>커뮤니티</Link>
        <ChannelVideos channelId={channelId} key={channelId} />
      </section>
      {chatOpen && <ChatPanel channelId={channelId} live={channel.data.live} onClose={() => setChatOpen(false)} key={channelId} />}
    </div>
  )
}

export default ChannelPage
