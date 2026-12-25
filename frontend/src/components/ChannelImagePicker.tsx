import { useMutation, useQueryClient, type QueryClient } from '@tanstack/react-query'
import { useEffect, useRef, useState, type ChangeEvent } from 'react'
import {
  deleteChannelImage,
  uploadChannelImage,
  type ChannelImageKind,
  type ChannelResponse,
} from '../api/channels.ts'
import { ApiError, errorMessage } from '../api/client.ts'
import ChannelBanner from './ChannelBanner.tsx'
import { channelImageUrl } from './channelImageUrl.ts'
import styles from './ChannelImagePicker.module.css'
import { BroadcastIcon } from './icons.tsx'
import { putInMyChannel } from './myChannelCache.ts'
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

const LABELS = { profile: '프로필 이미지', preview: '미리보기 이미지', banner: '배너' }

// nginx가 낸 413은 본문이 JSON이 아니다. Spring의 413과 같은 문구로 보인다
function reasonOf(error: unknown): string {
  if (error instanceof ImageRejectedError) return error.message
  return error instanceof ApiError && error.status === 413 ? IMAGE_TOO_LARGE_MESSAGE : errorMessage(error)
}

// 받아 둔 검색 결과는 다음에 열 때 다시 읽게 표시만 한다.
// 아직 답이 없는 검색은 저장 전 값으로 끝나며 그 표시를 지울 수 있어, 끊고 다시 보낸다
async function searchAgain(queryClient: QueryClient, search: 'broadcast-search' | 'channel-search') {
  const queryKey = [search]
  const waiting = queryClient
    .getQueryCache()
    .findAll({ queryKey, predicate: (query) => query.state.fetchStatus !== 'idle' })
  await queryClient.cancelQueries({ queryKey })
  void queryClient.invalidateQueries({ queryKey, refetchType: 'none' })
  void queryClient.refetchQueries({ queryKey, type: 'active', predicate: (query) => waiting.includes(query) })
}

// 올린 미리보기 이미지(#178). 없거나 읽지 못하면 방송 카드와 같은 기본 그림
function PreviewImage({ image }: { image: string | null }) {
  const [failed, setFailed] = useState<string | null>(null)

  if (!image || image === failed) {
    return (
      <span className={styles.preview} role="img" aria-label="기본 미리보기 이미지">
        <BroadcastIcon className={styles.previewIcon} />
      </span>
    )
  }
  return (
    <img className={styles.preview} src={channelImageUrl(image)} alt="미리보기 이미지" onError={() => setFailed(image)} />
  )
}

// 채널 관리와 방송하기의 이미지 한 칸(#177, #178). 파일을 고르면 잘린 모습을 먼저 보여 주고, 저장을 눌러야 올린다. 채널 이름의 저장과는 따로다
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
      await putInMyChannel(queryClient, updated.id, (current) => ({
        images: { ...current.images, [kind]: updated.images[kind] },
      }))
      setPicked(null)
      // 헤더의 프로필 이미지
      void queryClient.invalidateQueries({ queryKey: ['me'] })
      // 지금 다시 읽으면 nginx의 1초 캐시가 옛 값을 준다. 그 화면에 갈 때 읽게 표시만 한다
      void queryClient.invalidateQueries({ queryKey: ['channel', updated.id], refetchType: 'none' })
      void queryClient.invalidateQueries({ queryKey: ['following'], refetchType: 'none' })
      await Promise.all([searchAgain(queryClient, 'broadcast-search'), searchAgain(queryClient, 'channel-search')])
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

  const photoClassName = {
    profile: `${styles.profile} ${styles.profilePhoto}`,
    preview: styles.preview,
    banner: styles.bannerPreview,
  }[kind]
  let picture = {
    profile: <ProfileImage image={saved} iconClassName={styles.profile} photoClassName={photoClassName} />,
    preview: <PreviewImage image={saved} />,
    banner: <ChannelBanner image={saved} />,
  }[kind]
  if (picked) {
    picture = <img className={photoClassName} src={picked.url} alt="저장할 이미지 미리보기" />
  }
  const pickLabel = {
    profile: '이미지 수정',
    preview: saved ? '이미지 수정' : '이미지 추가',
    banner: saved ? '배너 수정' : '배너 추가',
  }[kind]

  return (
    <div className={styles.picker} role="group" aria-label={LABELS[kind]}>
      <div className={isProfile ? styles.profileRow : styles.wideRow}>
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
                className={kind === 'banner' && !saved ? styles.primaryButton : styles.button}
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
