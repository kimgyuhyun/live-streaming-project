import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef, useState, type ChangeEvent } from 'react'
import {
  deleteChannelImage,
  uploadChannelImage,
  type ChannelImageKind,
  type ChannelResponse,
} from '../api/channels.ts'
import { ApiError, errorMessage } from '../api/client.ts'
import ChannelBanner from './ChannelBanner.tsx'
import styles from './ChannelImagePicker.module.css'
import {
  IMAGE_FILE_TYPES,
  IMAGE_TOO_LARGE_MESSAGE,
  ImageRejectedError,
  prepareChannelImage,
} from './prepareChannelImage.ts'
import ProfileImage from './ProfileImage.tsx'

type Props = {
  kind: ChannelImageKind
  channel: ChannelResponse
  notes: string[]
}

const LABELS = { profile: '프로필 이미지', banner: '배너' }

// nginx가 낸 413은 본문이 JSON이 아니다. Spring의 413과 같은 문구로 보인다
function reasonOf(error: unknown): string {
  if (error instanceof ImageRejectedError) return error.message
  return error instanceof ApiError && error.status === 413 ? IMAGE_TOO_LARGE_MESSAGE : errorMessage(error)
}

// 채널 관리의 이미지 한 칸(#177). 파일을 고르면 잘린 모습을 먼저 보여 주고, 저장을 눌러야 올린다. 채널 이름의 저장과는 따로다
function ChannelImagePicker({ kind, channel, notes }: Props) {
  const queryClient = useQueryClient()
  const fileInput = useRef<HTMLInputElement>(null)
  const [preparing, setPreparing] = useState(false)
  const [picked, setPicked] = useState<{ image: Blob; url: string } | null>(null)
  const [rejection, setRejection] = useState<string | null>(null)
  // null이면 지운다
  const change = useMutation({
    mutationFn: (image: Blob | null) => (image ? uploadChannelImage(kind, image) : deleteChannelImage(kind)),
    onSuccess: async (updated) => {
      // 저장 전에 보낸 조회가 늦게 와서 옛 이미지로 되돌리지 않게 먼저 끊는다
      await queryClient.cancelQueries({ queryKey: ['myChannel'] })
      // 이번에 바꾼 종류만 옮긴다. 응답이 늦게 오면 다른 종류는 그 사이 바뀌었을 수 있다
      queryClient.setQueriesData<ChannelResponse>({ queryKey: ['myChannel'] }, (current) =>
        current?.id === updated.id
          ? { ...current, images: { ...current.images, [kind]: updated.images[kind] } }
          : current,
      )
      // 위에서 끊은 조회를 다시 한다. 다른 화면에 있을 때도 읽어 두어야 채널 관리로 돌아왔을 때 옛 이름이 입력란에 남지 않는다
      void queryClient.invalidateQueries({ queryKey: ['myChannel'], refetchType: 'all' })
      setPicked(null)
      // 헤더의 프로필 이미지
      void queryClient.invalidateQueries({ queryKey: ['me'] })
      // 지금 다시 읽으면 nginx의 1초 캐시가 옛 값을 준다. 그 화면에 갈 때 읽게 표시만 한다
      void queryClient.invalidateQueries({ queryKey: ['channel', updated.id], refetchType: 'none' })
      void queryClient.invalidateQueries({ queryKey: ['following'], refetchType: 'none' })
    },
  })

  useEffect(() => {
    if (picked) return () => URL.revokeObjectURL(picked.url)
  }, [picked])

  async function pick(e: ChangeEvent<HTMLInputElement>) {
    const file = e.target.files?.[0]
    // 같은 파일을 다시 골라도 알림이 오게 비운다
    e.target.value = ''
    if (!file) return

    change.reset()
    setRejection(null)
    setPreparing(true)
    try {
      const image = await prepareChannelImage(file, kind)
      setPicked({ image, url: URL.createObjectURL(image) })
    } catch (error) {
      setRejection(reasonOf(error))
    } finally {
      setPreparing(false)
    }
  }

  function cancel() {
    setPicked(null)
    change.reset()
  }

  const saved = channel.images[kind]
  const busy = preparing || change.isPending
  const reason = rejection ?? (change.isError ? reasonOf(change.error) : null)
  const isProfile = kind === 'profile'

  let picture = isProfile ? (
    <ProfileImage
      image={saved}
      iconClassName={styles.profile}
      photoClassName={`${styles.profile} ${styles.profilePhoto}`}
    />
  ) : (
    <ChannelBanner image={saved} />
  )
  if (picked) {
    const className = isProfile ? `${styles.profile} ${styles.profilePhoto}` : styles.bannerPreview
    picture = <img className={className} src={picked.url} alt="저장할 이미지 미리보기" />
  }
  const pickLabel = isProfile ? '이미지 수정' : saved ? '배너 수정' : '배너 추가'

  return (
    <div className={styles.picker} role="group" aria-label={LABELS[kind]}>
      <div className={isProfile ? styles.profileRow : styles.bannerRow}>
        {picture}
        <div className={styles.actions}>
          {picked ? (
            <>
              <button
                className={styles.primaryButton}
                type="button"
                disabled={busy}
                onClick={() => change.mutate(picked.image)}
              >
                저장
              </button>
              <button className={styles.button} type="button" disabled={busy} onClick={cancel}>
                취소
              </button>
            </>
          ) : (
            <>
              <button
                className={isProfile || saved ? styles.button : styles.primaryButton}
                type="button"
                disabled={busy}
                onClick={() => fileInput.current?.click()}
              >
                {pickLabel}
              </button>
              {saved && (
                <button
                  className={styles.button}
                  type="button"
                  disabled={busy}
                  onClick={() => {
                    setRejection(null)
                    change.mutate(null)
                  }}
                >
                  삭제
                </button>
              )}
            </>
          )}
        </div>
      </div>
      <input ref={fileInput} type="file" accept={IMAGE_FILE_TYPES.join(',')} hidden onChange={(e) => void pick(e)} />
      {reason && (
        <p className={styles.error} role="alert">
          {reason}
        </p>
      )}
      <ul className={styles.notes}>
        {notes.map((note) => (
          <li key={note}>{note}</li>
        ))}
      </ul>
    </div>
  )
}

export default ChannelImagePicker
