import styles from './ChatPanel.module.css'
import type { ChatMessage } from './useChat.ts'

interface ChatAuthorProps {
  nickname: string
  badge: ChatMessage['badge']
  // 있을 때만 닉네임이 버튼이 된다
  onSelect?: () => void
}

export default function ChatAuthor({ nickname, badge, onSelect }: ChatAuthorProps) {
  return (
    <span className={styles.author}>
      {onSelect ? (
        <button className={`${styles.nickname} ${styles.nicknameButton}`} type="button" onClick={onSelect}>
          {nickname}
        </button>
      ) : (
        <span className={styles.nickname}>{nickname}</span>
      )}
      {badge === 'STREAMER' && <span className={styles.streamerBadge}>스트리머</span>}
    </span>
  )
}
