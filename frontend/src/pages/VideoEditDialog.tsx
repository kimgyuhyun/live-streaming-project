import { useMutation, useQuery } from '@tanstack/react-query'
import { useEffect, useRef, useState, type FormEvent } from 'react'
import { fetchCategories } from '../api/categories.ts'
import { errorMessage } from '../api/client.ts'
import { editVideo, type StudioVideo, type VideoPatch } from '../api/videos.ts'
import form from '../styles/form.module.css'
import styles from './StudioVideosPage.module.css'

interface Props {
  video: StudioVideo
  onClose: () => void
  onSaved: () => void
}

export default function VideoEditDialog({ video, onClose, onSaved }: Props) {
  const dialog = useRef<HTMLDialogElement>(null)
  const [title, setTitle] = useState(video.title)
  const [category, setCategory] = useState<number | ''>(video.category?.id ?? '')
  const initialTags = video.tags.join(', ')
  const [tags, setTags] = useState(initialTags)
  const [visible, setVisible] = useState(video.isPublic)
  const categories = useQuery({ queryKey: ['categories'], queryFn: fetchCategories, staleTime: Infinity })
  const save = useMutation({
    mutationFn: (patch: VideoPatch) => editVideo(video.id, patch),
    onSuccess: onSaved,
  })

  useEffect(() => {
    dialog.current?.showModal()
  }, [])

  function submit(event: FormEvent) {
    event.preventDefault()
    if (save.isPending) return
    const patch: VideoPatch = {}
    if (title !== video.title) patch.title = title
    if (category !== (video.category?.id ?? '')) patch.categoryId = category === '' ? null : category
    if (tags !== initialTags) patch.tags = tags.trim() === '' ? [] : tags.split(',').map(tag => tag.trim())
    if (visible !== video.isPublic) patch.isPublic = visible
    if (Object.keys(patch).length === 0) onClose()
    else save.mutate(patch)
  }

  return (
    <dialog ref={dialog} className={styles.dialog} aria-labelledby="edit-title" onCancel={onClose}>
      <form className={form.form} onSubmit={submit}>
        <h2 id="edit-title">동영상 수정</h2>
        <label className={form.field}>
          제목
          <input className={form.input} value={title} onChange={event => setTitle(event.target.value)}
            required />
        </label>
        <label className={form.field}>
          카테고리
          <select className={form.input} value={category} disabled={!categories.data}
            onChange={event => setCategory(event.target.value === '' ? '' : Number(event.target.value))}>
            <option value="">없음</option>
            {categories.data?.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
          </select>
        </label>
        {categories.isError && <p role="alert">{errorMessage(categories.error)}</p>}
        <label className={form.field}>
          태그 (쉼표로 구분, 최대 5개)
          <input className={form.input} value={tags} onChange={event => setTags(event.target.value)} />
        </label>
        <label>
          <input type="checkbox" checked={visible} onChange={event => setVisible(event.target.checked)} /> 공개
        </label>
        {save.isError && <p className={form.error} role="alert">{errorMessage(save.error)}</p>}
        <button className={form.button} type="submit" disabled={save.isPending}>저장</button>
        <button type="button" disabled={save.isPending} onClick={onClose}>취소</button>
      </form>
    </dialog>
  )
}
