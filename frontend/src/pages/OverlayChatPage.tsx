import { useParams } from 'react-router'
import ChatAuthor from '../components/ChatAuthor.tsx'
import ChatDonation from '../components/ChatDonation.tsx'
import { useChat } from '../components/useChat.ts'
import styles from './Overlay.module.css'
import { useTransparentPage } from './overlay.ts'

// 방송 화면에 얹는 채팅창은 최근 메시지만 둔다(오래된 줄은 위로 밀려 사라진다)
export const OVERLAY_CHAT_LIMIT = 20

// OBS 브라우저 소스용 채팅창(/overlay/{채널ID}/chat). 비로그인 시청자처럼 채팅방에 붙어 읽기만 한다
function OverlayChatPage() {
  const channelId = Number(useParams().channelId)
  const { messages } = useChat(channelId)
  useTransparentPage()

  const shown = messages.filter((message) => message.type !== 'ERROR').slice(-OVERLAY_CHAT_LIMIT)

  return (
    <ul className={styles.chat}>
      {shown.map((message, i) => (
        <li key={i} className={styles.chatLine}>
          {message.type === 'DONATION' ? (
            <ChatDonation nickname={message.nickname} amount={message.amount} text={message.text} />
          ) : (
            <>
              <ChatAuthor nickname={message.nickname ?? ''} badge={message.badge} />
              <span className={styles.chatText}>{message.text}</span>
            </>
          )}
        </li>
      ))}
    </ul>
  )
}

export default OverlayChatPage
