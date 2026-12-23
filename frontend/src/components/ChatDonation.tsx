import styles from './ChatPanel.module.css'
import type { ChatDonationMessage } from './useChat.ts'

type ChatDonationProps = Pick<ChatDonationMessage, 'nickname' | 'amount' | 'text'> & {
  // 있을 때만 닉네임이 버튼이 된다
  onSelect?: () => void
}

export default function ChatDonation({ nickname, amount, text, onSelect }: ChatDonationProps) {
  return (
    <p className={styles.donation}>
      <strong>
        {onSelect ? (
          <button className={styles.nicknameButton} type="button" onClick={onSelect}>{nickname}</button>
        ) : nickname}
        님이 {amount.toLocaleString('ko-KR')}P 후원
      </strong>
      {text && <span>{text}</span>}
    </p>
  )
}
