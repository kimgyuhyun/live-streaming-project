import styles from './ChatPanel.module.css'
import type { ChatDonationMessage } from './useChat.ts'

export default function ChatDonation({ nickname, amount, text }: Pick<ChatDonationMessage, 'nickname' | 'amount' | 'text'>) {
  return (
    <p className={styles.donation}>
      <strong>{nickname}님이 {amount.toLocaleString('ko-KR')}P 후원</strong>
      {text && <span>{text}</span>}
    </p>
  )
}
