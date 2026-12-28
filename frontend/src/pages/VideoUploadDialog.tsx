import { useQuery } from '@tanstack/react-query'
import { useEffect, useRef, useState, type FormEvent } from 'react'
import { fetchCategories } from '../api/categories.ts'
import { ApiError, errorMessage } from '../api/client.ts'
import { cancelUpload, completeUpload, putVideo, startUpload, type UploadTicket } from '../api/videoUpload.ts'
import form from '../styles/form.module.css'
import styles from './StudioVideosPage.module.css'

interface Props {
  onClose: () => void
  onComplete: (videoId: number) => void
}

export default function VideoUploadDialog({ onClose, onComplete }: Props) {
  const dialog = useRef<HTMLDialogElement>(null)
  const active = useRef<UploadTicket | null>(null)
  const closed = useRef(false)
  const [file, setFile] = useState<File | null>(null)
  const [title, setTitle] = useState('')
  const [category, setCategory] = useState('')
  const [tags, setTags] = useState('')
  const [progress, setProgress] = useState<number | null>(null)
  const [error, setError] = useState('')
  const [replace, setReplace] = useState(false)
  const [retrying, setRetrying] = useState(false)
  const categories = useQuery({ queryKey: ['categories'], queryFn: fetchCategories, staleTime: Infinity })

  function cancel() {
    closed.current = true
    const ticket = active.current
    active.current = null
    if (ticket) void cancelUpload(ticket).catch(() => {
      // 연결이 끊긴 경우 서버가 시작 후 70분에 회수한다.
    })
  }

  useEffect(() => {
    closed.current = false
    dialog.current?.showModal()
    window.addEventListener('pagehide', cancel)
    return () => {
      window.removeEventListener('pagehide', cancel)
      cancel()
    }
  }, [])

  function close() {
    cancel()
    onClose()
  }

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!file || progress !== null) return
    setError('')
    let ticket = active.current
    let sent = ticket !== null
    setProgress(sent ? 100 : 0)
    try {
      if (!ticket) {
        ticket = await startUpload({
          title: title.trim(), sizeBytes: file.size,
          ...(category && { categoryId: Number(category) }),
          ...(tags.trim() && { tags: tags.split(',').map(tag => tag.trim()) }),
          ...(replace && { replacePrevious: true }),
        })
        if (closed.current) {
          await cancelUpload(ticket)
          return
        }
        active.current = ticket
        await putVideo(ticket, file, setProgress)
        if (closed.current) return
        sent = true
      }
      await completeUpload(ticket.videoId)
      active.current = null
      if (!closed.current) onComplete(ticket.videoId)
    } catch (failure) {
      if (closed.current) return
      if (sent && failure instanceof ApiError && failure.status === 404) {
        active.current = null
        setRetrying(false)
        setError('올리기 시간이 지났습니다. 다시 올려 주세요')
        setProgress(null)
        return
      }
      if (sent) {
        setRetrying(true)
        setError('완료를 확인하지 못했습니다. 다시 시도해 주세요')
        setProgress(null)
        return
      }
      active.current = null
      if (ticket) void cancelUpload(ticket).catch(() => {
        // 서버의 만료 회차에 맡긴다.
      })
      const conflict = failure instanceof ApiError && failure.status === 409
        && (failure.body as { code?: string } | null)?.code === 'VIDEO_UPLOAD_IN_PROGRESS'
      setReplace(conflict)
      setError(conflict ? '이미 올리는 중인 동영상이 있습니다'
        : failure instanceof ApiError ? errorMessage(failure) : '올리지 못했습니다. 다시 시도해 주세요')
      setProgress(null)
    }
  }

  const pending = progress !== null
  return (
    <dialog ref={dialog} className={styles.dialog} aria-labelledby="upload-title" onCancel={close}>
      <form className={form.form} onSubmit={submit}>
        <h2 id="upload-title">동영상 올리기</h2>
        <label className={form.field}>
          동영상 파일
          <input type="file" accept=".mp4,video/mp4" disabled={pending || retrying} onChange={event => {
            const next = event.target.files?.[0] ?? null
            setFile(next)
            setTitle(Array.from(next?.name.replace(/\.[^.]*$/, '') ?? '').slice(0, 50).join(''))
            setReplace(false)
            setError('')
          }} />
        </label>
        <p>MP4(H.264, AAC) · 최대 300MB, 30분</p>
        <label className={form.field}>
          제목
          <input className={form.input} required value={title} disabled={pending || retrying}
            onChange={event => setTitle(event.target.value)} />
        </label>
        <label className={form.field}>
          카테고리
          <select className={form.input} value={category} disabled={pending || retrying || !categories.data}
            onChange={event => setCategory(event.target.value)}>
            <option value="">없음</option>
            {categories.data?.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
          </select>
        </label>
        <label className={form.field}>
          태그 (쉼표로 구분, 최대 5개)
          <input className={form.input} value={tags} disabled={pending || retrying}
            onChange={event => setTags(event.target.value)} />
        </label>
        {categories.isError && <p role="alert">{errorMessage(categories.error)}</p>}
        {error && <p className={form.error} role="alert">{error}</p>}
        {pending ? (
          <label className={form.field}>
            {progress}%
            <progress aria-label="올리기 진행률" value={progress} max={100} />
          </label>
        ) : (
          <button type="submit" className={form.button} disabled={!file}>
            {retrying ? '다시 시도' : replace ? '이전 것을 취소하고 올리기' : '올리기'}
          </button>
        )}
        <button type="button" onClick={close}>취소</button>
      </form>
    </dialog>
  )
}
