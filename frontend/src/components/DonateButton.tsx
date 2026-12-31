import { useQuery } from '@tanstack/react-query'
import { useState, type ButtonHTMLAttributes, type ReactElement } from 'react'
import { useNavigate } from 'react-router'
import { ApiError } from '../api/client.ts'
import { fetchFollowStatus } from '../api/follows.ts'
import { donateButtonState, type Viewer } from '../pages/donationRules.ts'
import DonationModal from './DonationModal.tsx'

type Props = {
  channelId: number
  live: boolean
} & Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'type' | 'onClick' | 'disabled'>

// 팔로우 여부 응답으로 누가 보는지 정한다(FollowButton과 같은 쿼리라 요청이 늘지 않는다). 모르면 null.
// 다시 조회하다 실패하면 받아 둔 값으로 본다. 내 채널(400)은 받아 둔 값보다 먼저 본다
function viewerOf(status: { data: unknown; error: unknown }): Viewer | null {
  if (status.error instanceof ApiError && status.error.status === 401) return 'loggedOut'
  if (status.error instanceof ApiError && status.error.status === 400) return 'own'
  return status.data === undefined ? null : 'member'
}

// 채팅 칸과 접힌 채팅 옆의 후원 버튼(#73). 비로그인이면 로그인 화면, 내 채널이면 그리지 않고, 오프라인이면 막는다.
// 모양(className·aria-label·글자)은 놓는 자리가 정한다
function DonateButton({ channelId, live, ...buttonProps }: Props): ReactElement | null {
  const navigate = useNavigate()
  const [open, setOpen] = useState(false)
  const status = useQuery({
    queryKey: ['follow', channelId],
    queryFn: () => fetchFollowStatus(channelId),
    // 401·400은 다시 물어도 같다
    retry: false,
  })
  const viewer = viewerOf(status)
  if (viewer === null) return null
  const state = donateButtonState(viewer, live)
  if (state === 'hidden') return null

  return (
    <>
      <button
        {...buttonProps}
        type="button"
        disabled={state === 'disabled'}
        onClick={() => (state === 'login' ? navigate('/login') : setOpen(true))}
      />
      {open && <DonationModal channelId={channelId} onClose={() => setOpen(false)} />}
    </>
  )
}

export default DonateButton
