import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef, useState, type FormEvent, type ReactElement } from 'react'
import { useLocation } from 'react-router'
import { addBannedWord, deleteBannedWord, fetchBannedWords } from '../api/chatBannedWords.ts'
import { errorMessage } from '../api/client.ts'
import { CloseIcon } from '../components/icons.tsx'
import modal from '../components/PointChargeModal.module.css'
import form from '../styles/form.module.css'
import styles from './BannedWords.module.css'
import parts from './StudioSettingsPage.module.css'

// 채팅 설정 카드의 금칙어 줄과, "금칙어 관리"를 누르면 열리는 목록 창
function BannedWords({ memberId }: { memberId: number }): ReactElement {
  const client = useQueryClient()
  const queryKey = ['chatBannedWords', memberId]
  const query = useQuery({ queryKey, queryFn: fetchBannedWords })
  const [open, setOpen] = useState(false)
  const [word, setWord] = useState('')
  const save = useMutation({
    mutationFn: async (change: { add: string } | { deleteId: number }) => {
      if ('add' in change) await addBannedWord(change.add)
      else await deleteBannedWord(change.deleteId)
    },
    onSuccess: (_result, change) => {
      // 저장하는 동안 다음 단어를 적기 시작했으면 그대로 둔다
      if ('add' in change) setWord((current) => (current === change.add ? '' : current))
    },
    // 실패해도 다시 읽는다. 다른 탭에서 먼저 바꿔 실패했을 수 있다
    onSettled: () => client.invalidateQueries({ queryKey }),
  })

  // 대시보드의 "금칙어 설정"(#banned-words)으로 왔으면 이 줄을 보인다
  const row = useRef<HTMLDivElement>(null)
  const { hash } = useLocation()
  useEffect(() => {
    if (hash === '#banned-words') row.current?.scrollIntoView({ block: 'center' })
  }, [hash])

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    save.mutate({ add: word })
  }

  // 창을 닫거나 입력을 고치면 지난 실패를 지운다. 저장 중에 지우면 그 저장의 실패를 알릴 수 없다
  function clearFailure() {
    if (save.isError) save.reset()
  }

  const failure = save.error ?? query.error
  const alert = failure && <p className={parts.error} role="alert">{errorMessage(failure)}</p>

  return (
    <>
      <div ref={row} className={parts.row} role="group" aria-labelledby="banned-words-label">
        <span className={parts.label} id="banned-words-label">채팅 금칙어 설정</span>
        <div className={parts.inline}>
          {query.data && (
            <span>등록된 금칙어 <span className={parts.accent}>{query.data.length}개</span></span>
          )}
          <button className={parts.secondaryButton} type="button" onClick={() => setOpen(true)}>
            금칙어 관리
          </button>
          {!open && alert}
        </div>
      </div>
      {open && (
        <div className={modal.backdrop}>
          <div className={modal.dialog} role="dialog" aria-modal="true" aria-labelledby="banned-words-title">
            <div className={modal.head}>
              <h2 id="banned-words-title" className={modal.title}>금칙어 관리</h2>
              <button
                className={modal.close}
                type="button"
                aria-label="닫기"
                onClick={() => {
                  clearFailure()
                  setOpen(false)
                }}
              >
                <CloseIcon className={modal.closeIcon} />
              </button>
            </div>
            <div className={modal.body}>
              <form className={parts.inline} onSubmit={handleSubmit}>
                <input
                  className={`${form.input} ${styles.input}`}
                  aria-label="금칙어"
                  placeholder="금칙어를 입력해 주세요."
                  value={word}
                  onChange={(e) => {
                    clearFailure()
                    setWord(e.target.value)
                  }}
                />
                <button
                  className={parts.primaryButton}
                  type="submit"
                  disabled={word.trim() === '' || save.isPending}
                >
                  등록
                </button>
              </form>
              {alert}
              <ul className={parts.notes}>
                <li>짧은 단어는 다른 말까지 막을 수 있습니다.</li>
                <li>금칙어는 1~20자로 100개까지 등록할 수 있습니다.</li>
                <li>금칙어가 들어간 채팅과 후원 메시지는 보낼 수 없습니다.</li>
              </ul>
              <ul className={styles.list} aria-label="등록된 금칙어">
                {query.data?.map((item) => (
                  <li key={item.id} className={styles.item} aria-label={item.word}>
                    <span className={parts.value}>{item.word}</span>
                    <button
                      className={parts.secondaryButton}
                      type="button"
                      aria-label={`${item.word} 삭제`}
                      disabled={save.isPending}
                      onClick={() => save.mutate({ deleteId: item.id })}
                    >
                      삭제
                    </button>
                  </li>
                ))}
              </ul>
              {query.data?.length === 0 && <p className={parts.muted}>등록된 금칙어가 없습니다.</p>}
            </div>
          </div>
        </div>
      )}
    </>
  )
}

export default BannedWords
