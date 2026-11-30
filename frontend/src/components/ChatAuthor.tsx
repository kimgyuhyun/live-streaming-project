import styles from './ChatPanel.module.css'
import type { ChatMessage } from './useChat.ts'

export default function ChatAuthor({ nickname, badge }: { nickname: string; badge: ChatMessage['badge'] }) {
  return (
    <span className={styles.author}>
      <span className={styles.nickname}>{nickname}</span>
      {badge === 'STREAMER' && <span className={styles.streamerBadge}>스트리머</span>}
      {badge === 'BOT' && <span className={styles.botBadge}>봇</span>}
    </span>
  )
}
