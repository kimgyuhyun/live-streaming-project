import { useMutation } from '@tanstack/react-query'
import { useState } from 'react'
import { restrictMember, type RestrictionDuration } from '../api/chatRestrictions.ts'
import { errorMessage } from '../api/client.ts'
import form from '../styles/form.module.css'
import ConfirmModal from './ConfirmModal.tsx'
import { RESTRICTION_DURATIONS } from './restrictionDurations.ts'
import styles from './RestrictMemberModal.module.css'

export interface RestrictMemberModalProps {
  memberId: number
  nickname: string
  onClose: () => void
}

// 채팅에서 고른 회원의 활동을 제한하는 팝업. 닉네임이 그사이 바뀌어도 같은 회원을 막도록 회원 번호로 보낸다
function RestrictMemberModal({ memberId, nickname, onClose }: RestrictMemberModalProps) {
  const [duration, setDuration] = useState<RestrictionDuration>('TEN_MINUTES')
  const [reason, setReason] = useState('')
  const restrict = useMutation({
    mutationFn: () => restrictMember({ memberId, duration, reason }),
    onSuccess: onClose,
  })

  return (
    <ConfirmModal
      title="활동 제한"
      confirmLabel="제한"
      onConfirm={() => {
        if (!restrict.isPending) restrict.mutate()
      }}
      onClose={onClose}
    >
      <p>
        <strong>{nickname}</strong>님의 채팅과 후원을 막습니다.
      </p>
      <p>지난 다시보기의 채팅과 후원 알림은 가려지며 되돌릴 수 없습니다</p>
      <p>댓글 작성과 수정이 제한됩니다. 기존 댓글은 남습니다</p>
      <p>커뮤니티 게시글에 새로 좋아요를 누를 수 없습니다</p>
      <fieldset className={styles.durations}>
        <legend className={styles.legend}>제한 기간</legend>
        {RESTRICTION_DURATIONS.map(({ value, label }) => (
          <label key={value} className={styles.duration}>
            <input
              type="radio"
              name="restriction-duration"
              value={value}
              checked={duration === value}
              onChange={() => setDuration(value)}
            />
            {label}
          </label>
        ))}
      </fieldset>
      <label className={`${form.field} ${styles.reason}`}>
        사유
        <input className={form.input} value={reason} onChange={(e) => setReason(e.target.value)} />
      </label>
      {restrict.isError && <p className={form.error} role="alert">{errorMessage(restrict.error)}</p>}
    </ConfirmModal>
  )
}

export default RestrictMemberModal
