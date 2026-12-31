import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { useNavigate } from 'react-router'
import type { ChannelResponse } from '../api/channels.ts'
import { ApiError } from '../api/client.ts'
import { disableNotifications, enableNotifications, fetchFollowStatus, follow, unfollow } from '../api/follows.ts'
import tip from '../styles/tooltip.module.css'
import ConfirmModal from '../components/ConfirmModal.tsx'
import { BellIcon, HeartIcon } from '../components/icons.tsx'
import styles from './ChannelPage.module.css'

interface FollowButtonProps {
  channelId: number
  // 팔로우 취소 안내에 보이는 채널 이름
  channelName: string
}

// 채널 페이지의 팔로우 버튼. 팔로우 여부는 채널 조회와 따로 묻는다(채널 조회는 nginx가 1초 캐시한다)
// 401이면 비로그인으로 보고 누르면 로그인 화면으로, 내 채널(400 CANNOT_FOLLOW_OWN_CHANNEL)이면 그리지 않는다
// 팔로잉을 누르면 바로 끊지 않고 팔로우 취소 안내로 한 번 더 묻는다. 팔로잉이면 옆에 알림 종을 둔다
function FollowButton({ channelId, channelName }: FollowButtonProps) {
  const queryClient = useQueryClient()
  const [confirmingUnfollow, setConfirmingUnfollow] = useState(false)
  const navigate = useNavigate()
  const status = useQuery({
    queryKey: ['follow', channelId],
    queryFn: () => fetchFollowStatus(channelId),
    // 401·400은 다시 물어도 같다
    retry: false,
  })
  const toggle = useMutation({
    mutationFn: (next: boolean) => (next ? follow(channelId) : unfollow(channelId)),
    // 채널 조회가 1초 캐시라 다시 묻지 않고 받아 둔 값을 고친다
    onSuccess: async (_, next) => {
      queryClient.setQueryData(['follow', channelId], { following: next, notifying: next })
      notifications.reset()
      queryClient.setQueryData<ChannelResponse>(['channel', channelId], (channel) =>
        channel && { ...channel, followerCount: channel.followerCount + (next ? 1 : -1) },
      )
      const queryKey = ['community', 'following']
      await queryClient.cancelQueries({ queryKey })
      void queryClient.invalidateQueries({ queryKey })
    },
  })

  const notifications = useMutation({
    mutationFn: (next: boolean) => next ? enableNotifications(channelId) : disableNotifications(channelId),
    onSuccess: async (_, notifying) => {
      await queryClient.cancelQueries({ queryKey: ['follow', channelId], exact: true })
      queryClient.setQueryData(['follow', channelId], { following: true, notifying })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) void status.refetch()
    },
  })

  if (status.isPending) return null
  const loggedOut = status.error instanceof ApiError && status.error.status === 401
  const own = status.error instanceof ApiError && status.error.status === 400
  // 내 채널이거나 팔로우 여부를 한 번도 읽지 못했으면 버튼을 그리지 않는다. 다시 조회하다 실패하면 받아 둔 값으로 그린다
  if (!loggedOut && (own || !status.data)) return null

  const following = status.data?.following ?? false
  const notifying = status.data?.notifying ?? false
  const onClick = () => {
    if (loggedOut) navigate('/login')
    else if (following) setConfirmingUnfollow(true)
    else toggle.mutate(true)
  }

  return (
    <>
      <button
        className={`${styles.button} ${following ? styles.following : styles.primary}`}
        type="button"
        onClick={onClick}
        disabled={toggle.isPending || notifications.isPending}
      >
        <HeartIcon className={styles.buttonIcon} filled={following} />
        {following ? '팔로잉' : '팔로우'}
      </button>
      {following && (
        <button
          className={`${styles.button} ${styles.round} ${tip.tooltip}`}
          type="button"
          aria-label="방송 시작 알림"
          aria-pressed={notifying}
          data-tooltip={notifying ? '알림 끄기' : '알림 켜기'}
          disabled={notifications.isPending || toggle.isPending}
          onClick={() => notifications.mutate(!notifying)}
        >
          <BellIcon className={styles.buttonIcon} muted={!notifying} />
        </button>
      )}
      {notifications.isError && (
        <span className={styles.notificationError} role="alert">알림 설정을 바꾸지 못했습니다</span>
      )}
      {confirmingUnfollow && (
        <ConfirmModal
          title="팔로우 취소 안내"
          confirmLabel="팔로우 취소"
          cancelLabel="닫기"
          onClose={() => setConfirmingUnfollow(false)}
          onConfirm={() => {
            setConfirmingUnfollow(false)
            toggle.mutate(false)
          }}
        >
          <p>
            {channelName}
            <br />
            팔로우를 취소하시겠습니까?
          </p>
        </ConfirmModal>
      )}
    </>
  )
}

export default FollowButton
