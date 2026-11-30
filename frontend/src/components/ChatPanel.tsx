import { useEffect, useRef, useState, type FormEvent } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router'
import { fetchMe } from '../api/members.ts'
import tip from '../styles/tooltip.module.css'
import styles from './ChatPanel.module.css'
import { CoinIcon, MoreVerticalIcon, PanelCloseIcon, SmileIcon } from './icons.tsx'
import { useChat } from './useChat.ts'

export interface ChatPanelProps {
  channelId: number
  // 방송 중이면 true. 후원 버튼이 오프라인에서 눌리지 않게 한다(#73)
  live: boolean
  onClose: () => void
}

function ChatPanel({ channelId, onClose }: ChatPanelProps) {
  const [message, setMessage] = useState('')
  const [notice, setNotice] = useState<string | null>(null)
  const chat = useChat(channelId)
  const member = useQuery({ queryKey: ['me'], queryFn: fetchMe, retry: false })
  const isAnonymous = member.data === undefined
  const messagesRef = useRef<HTMLDivElement>(null)

  useEffect(() => {
    const messages = messagesRef.current
    if (messages) messages.scrollTop = messages.scrollHeight
  }, [chat.messages])

  function handleSubmit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    chat.send(message)
    setMessage('')
  }

  return (
    <aside className={styles.chat} aria-label="채팅">
      <div className={styles.header}>
        <button
          className={[styles.iconButton, tip.tooltip, tip.alignStart].join(' ')}
          type="button"
          aria-label="채팅 접기"
          data-tooltip="채팅 접기"
          onClick={onClose}
        >
          <PanelCloseIcon className={styles.icon} />
        </button>
        <h2 className={styles.title}>채팅</h2>
        <button className={styles.iconButton} type="button" aria-label="채팅 설정">
          <MoreVerticalIcon className={styles.icon} />
        </button>
      </div>

      <div className={styles.messages} ref={messagesRef} aria-live="polite">
        {chat.messages.length === 0 && <p className={styles.empty}>아직 채팅이 없습니다</p>}
        {chat.messages.map((item, index) =>
          item.type === 'CHAT' ? (
            <p className={styles.message} key={String(item.sentAt ?? index) + '-' + index}>
              {item.nickname && <span className={styles.nickname}>{item.nickname}</span>}
              <span>{item.text}</span>
            </p>
          ) : (
            <p className={styles.notice} role="status" key={'error-' + index}>
              {item.message}
            </p>
          ),
        )}
      </div>

      {isAnonymous || chat.loginRequired ? (
        <p className={styles.loginPrompt}>
          <Link className={styles.loginLink} to="/login">로그인하고 채팅에 참여하세요</Link>
        </p>
      ) : (
        <form className={styles.form} onSubmit={handleSubmit}>
          <div className={styles.inputBox}>
            <input
              className={styles.input}
              value={message}
              onChange={(e) => setMessage(e.target.value)}
              placeholder="채팅을 입력해주세요"
              aria-label="채팅 입력"
            />
            <button className={styles.iconButton} type="button" aria-label="이모티콘">
              <SmileIcon className={styles.icon} />
            </button>
          </div>
          {notice && (
            <p className={styles.notice} role="status">
              {notice}
            </p>
          )}
          <div className={styles.bar}>
            <button className={styles.donate} type="button" onClick={() => setNotice('후원은 준비 중입니다')}>
              <CoinIcon className={styles.icon} />
              후원하기
            </button>
            <button className={styles.send} type="submit">
              채팅
            </button>
          </div>
        </form>
      )}
    </aside>
  )
}

export default ChatPanel
