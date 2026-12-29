import { useInfiniteQuery, useMutation, useQueryClient, type InfiniteData } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import { Link, useOutletContext, useSearchParams } from 'react-router'
import { errorMessage } from '../api/client.ts'
import type { MemberResponse } from '../api/members.ts'
import { deleteVideo, fetchStudioVideos, retryVideo, type StudioVideo, type StudioVideoPage } from '../api/videos.ts'
import ConfirmModal from '../components/ConfirmModal.tsx'
import { BroadcastIcon } from '../components/icons.tsx'
import { formatDuration } from './videoFormat.ts'
import VideoEditDialog from './VideoEditDialog.tsx'
import VideoUploadDialog from './VideoUploadDialog.tsx'
import form from '../styles/form.module.css'
import styles from './StudioVideosPage.module.css'

function statusText(video: StudioVideo) {
  if (video.status === 'PROCESSING') return '저장 중'
  if (video.status === 'READY') return video.isPublic ? '공개' : '비공개'
  if (video.failureReason === 'NO_RECORDING') return '녹화된 영상이 없어 저장하지 못했습니다'
  if (video.failureReason === 'RECORDING_LIMIT') return '동시에 녹화할 수 있는 방송 수를 넘어 저장하지 못했습니다'
  if (video.failureReason === 'INVALID_FORMAT') return 'MP4(H.264, AAC) 파일만 올릴 수 있습니다'
  if (video.failureReason === 'TOO_LARGE') return '300MB, 30분 이하 영상만 올릴 수 있습니다'
  if (video.failureReason === 'UNREADABLE') return '파일을 읽을 수 없습니다. 다른 파일을 올려 주세요'
  if (video.failureReason === 'UPLOAD_MISSING') return '올리지 못했습니다. 다시 시도해 주세요'
  return video.retryable ? '저장하지 못했습니다. 다시 시도해 주세요' : '저장하지 못했습니다'
}

function StudioVideosPage() {
  const { id } = useOutletContext<MemberResponse>()
  return <VideoList key={id} memberId={id} />
}

function VideoList({ memberId }: { memberId: number }) {
  const client = useQueryClient()
  const queryKey = ['studioVideos', memberId]
  const [editing, setEditing] = useState<StudioVideo | null>(null)
  const [params, setParams] = useSearchParams()
  const uploading = params.get('upload') === '1'
  function setUploading(open: boolean) {
    const next = new URLSearchParams(params)
    if (open) next.set('upload', '1')
    else next.delete('upload')
    setParams(next, { replace: true })
  }
  const [deleting, setDeleting] = useState<StudioVideo | null>(null)
  const list = useInfiniteQuery({
    queryKey,
    queryFn: ({ pageParam }) => fetchStudioVideos(pageParam),
    initialPageParam: 0,
    getNextPageParam: (last, pages) => last.hasMore ? pages.length * 20 : undefined,
    refetchInterval: query => query.state.data?.pages.some(page =>
      page.items.some(video => video.status === 'PROCESSING'),
    ) ? 10000 : false,
  })
  const [now, setNow] = useState(Date.now)
  const retrying = useRef(false)
  const videos = list.data?.pages.flatMap(page => page.items).map(video =>
    video.retryUntil && Date.parse(video.retryUntil) <= now ? { ...video, retryable: false } : video,
  ) ?? []
  const nextExpiry = Math.min(...videos.filter(video => video.retryable && video.retryUntil)
    .map(video => Date.parse(video.retryUntil!)))

  useEffect(() => {
    if (!Number.isFinite(nextExpiry)) return
    const timer = setTimeout(() => setNow(Date.now()), nextExpiry - Date.now())
    return () => clearTimeout(timer)
  }, [nextExpiry])

  function refresh(video: StudioVideo) {
    void client.invalidateQueries({ queryKey })
    void client.invalidateQueries({ queryKey: ['channelVideos', video.channel.id] })
    void client.invalidateQueries({ queryKey: ['video', video.id] })
  }

  const remove = useMutation({
    mutationFn: (video: StudioVideo) => deleteVideo(video.id),
    onSuccess: async (_, video) => {
      await client.cancelQueries({ queryKey })
      client.setQueryData<InfiniteData<StudioVideoPage>>(queryKey, current => current && ({
        ...current,
        pages: current.pages.map(page => ({ ...page, items: page.items.filter(item => item.id !== video.id) })),
      }))
      setDeleting(null)
      refresh(video)
    },
    onError: () => setDeleting(null),
  })
  const retry = useMutation({
    mutationFn: (video: StudioVideo) => retryVideo(video.id),
    onSettled: async () => {
      try {
        await client.invalidateQueries({ queryKey })
      } finally {
        retrying.current = false
      }
    },
  })

  function restart(video: StudioVideo) {
    if (retrying.current) return
    retrying.current = true
    retry.mutate(video)
  }
  const failure = list.error ?? remove.error ?? retry.error

  return (
    <div className={styles.page}>
      <div className={styles.header}>
        <h1 className={styles.title}>동영상</h1>
        <p>저장 공간이 부족하면 오래된 다시보기부터 삭제됩니다</p>
        <button type="button" className={form.button} onClick={() => setUploading(true)}>동영상 올리기</button>
      </div>
      {uploading && <VideoUploadDialog onClose={() => setUploading(false)} onComplete={() => {
        setUploading(false)
        void client.invalidateQueries({ queryKey })
      }} />}
      {failure && <p role="alert">{errorMessage(failure)}</p>}
      {list.isError && <button type="button" onClick={() => void list.refetch()}>다시 시도</button>}
      <div className={styles.card}>
        <div className={styles.tableWrap}>
          <table className={styles.table} aria-label="동영상 목록">
            <thead>
              <tr>
                <th scope="col" className={styles.videoColumn}>영상</th>
                <th scope="col">만든 날</th>
                <th scope="col">조회수</th>
                <th scope="col">상태</th>
                <th scope="col">액션</th>
              </tr>
            </thead>
            <tbody>
              {videos.map(video => (
                <tr key={video.id}>
                  <td>
                    <div className={styles.video}>
                      <div className={styles.thumb}>
                        <BroadcastIcon />
                        {video.imageName && <img alt="" src={`/video-images/${video.imageName}`}
                          onError={event => { event.currentTarget.hidden = true }} />}
                      </div>
                      <div>
                        {video.status === 'READY'
                          ? <Link to={`/videos/${video.id}`}>{video.title}</Link> : <p>{video.title}</p>}
                        <p>{video.kind === 'REPLAY' ? '다시보기' : '업로드'}</p>
                        {video.durationSeconds != null && <p>{formatDuration(video.durationSeconds).replace(/^0/, '')}</p>}
                        {video.partial && <p>방송의 일부만 저장되었습니다</p>}
                        {video.category && <p>{video.category.name}</p>}
                        {video.tags.length > 0 && <p>{video.tags.map(tag => '#' + tag).join(' ')}</p>}
                      </div>
                    </div>
                  </td>
                  <td>{new Date(video.createdAt).toLocaleDateString('ko-KR')}</td>
                  <td className={styles.count}>{video.views}</td>
                  <td>{statusText(video)}</td>
                  <td>
                    {video.status === 'READY' && <button type="button" onClick={() => setEditing(video)}>수정</button>}
                    {video.retryable && <button type="button" disabled={retry.isPending}
                      onClick={() => restart(video)}>다시 시도</button>}
                    {video.status !== 'PROCESSING' && <button type="button" disabled={remove.isPending}
                      onClick={() => setDeleting(video)}>삭제</button>}
                  </td>
                </tr>
              ))}
              {!videos.length && !list.isError && (
                <tr><td colSpan={5} className={styles.emptyCell}>
                  {list.isPending ? '불러오는 중' : '아직 동영상이 없습니다'}
                </td></tr>
              )}
            </tbody>
          </table>
        </div>
        {list.hasNextPage && <button type="button" disabled={list.isFetching}
          onClick={() => void list.fetchNextPage()}>더보기</button>}
      </div>
      {editing && <VideoEditDialog video={editing} onClose={() => setEditing(null)}
        onSaved={() => { refresh(editing); setEditing(null) }} />}
      {deleting && <ConfirmModal title="동영상 삭제" confirmLabel="삭제"
        onClose={() => setDeleting(null)} onConfirm={() => { if (!remove.isPending) remove.mutate(deleting) }}>
        <p>{deleting.title}</p>
        <p>삭제한 동영상은 복구할 수 없습니다.</p>
      </ConfirmModal>}
    </div>
  )
}

export default StudioVideosPage
