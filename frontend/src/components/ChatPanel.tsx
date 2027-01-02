import { useEffect, useId, useRef, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router'
import { ApiError } from '../api/client.ts'
import { fetchFollowStatus } from '../api/follows.ts'
import { fetchMe } from '../api/members.ts'
import tip from '../styles/tooltip.module.css'
import ChatAuthor from './ChatAuthor.tsx'
import ChatDonation from './ChatDonation.tsx'
import DonateButton from './DonateButton.tsx'
import styles from './ChatPanel.module.css'
import { CoinIcon, MegaphoneIcon, MoreVerticalIcon, PanelCloseIcon, SmileIcon } from './icons.tsx'
import RestrictMemberModal from './RestrictMemberModal.tsx'
import { useChat, type ChatDonationMessage, type ChatMessage } from './useChat.ts'
import { useChatInput } from './useChatInput.ts'
import { useFollowLatest } from './useFollowLatest.ts'
import { useStudioEntry } from './useStudioEntry.tsx'

// 이모티콘 버튼으로 여는 목록. 코드 한 점(code point)짜리 유니코드 이모지만 둔다
const EMOJIS = [
  '😀', '😂', '🤣', '😊', '😍', '🥰', '😎', '🤔', '😮', '😢',
  '😭', '😡', '👍', '👏', '🙏', '🙌', '🔥', '💯', '💕', '🎉',
]

export interface ChatPanelProps {
  channelId: number
  // 방송 중이면 true. 후원 버튼이 오프라인에서 눌리지 않게 한다(#73)
  live: boolean
  onClose: () => void
}

function ChatPanel({ channelId, live, onClose }: ChatPanelProps) {
  const chatFormId = useId()
  const chat = useChat(channelId, true)
  const { enterAfterTerms, termsModal } = useStudioEntry()
  const member = useQuery({ queryKey: ['me'], queryFn: fetchMe, retry: false })
  const isAnonymous = member.data === undefined
  // 연결의 회원은 열 때 정해진다. 로그인이 풀린 적이 있으면(회원 조회의 401, 채팅의 LOGIN_REQUIRED)
  // 그 뒤 회원 조회가 새로 성공할 때 연결을 한 번 새로 연다. 다시 조회하는 동안 앞의 401이 지워지므로 따로 기억한다
  const needsReopen = useRef(false)
  const { reopen } = chat
  useEffect(() => {
    if (member.error instanceof ApiError && member.error.status === 401) {
      needsReopen.current = true
    } else if (member.isSuccess && needsReopen.current) {
      needsReopen.current = false
      reopen()
    }
    // 성공에서 성공으로 이어진 조회는 dataUpdatedAt만 바뀐다
  }, [member.error, member.isSuccess, member.dataUpdatedAt, reopen])
  // 채팅 연결만 옛 세션일 수 있으므로 회원을 한 번 다시 조회한다. 성공하면 위에서 연결을 새로 연다
  const { refetch: refetchMember } = member
  useEffect(() => {
    if (!chat.loginRequired) return
    needsReopen.current = true
    void refetchMember()
  }, [chat.loginRequired, refetchMember])
  // 내 채널이면 400이다. 후원 버튼과 같은 쿼리라 요청이 늘지 않는다
  const followStatus = useQuery({
    queryKey: ['follow', channelId],
    queryFn: () => fetchFollowStatus(channelId),
    retry: false,
  })
  const ownChannel = followStatus.error instanceof ApiError && followStatus.error.status === 400 &&
    (followStatus.error.body as { code?: string } | null)?.code === 'CANNOT_FOLLOW_OWN_CHANNEL'
  const [restricting, setRestricting] = useState<{ memberId: number; nickname: string } | null>(null)
  const { listRef, handleScroll, follow } = useFollowLatest(chat.messages)
  const { message, changeMessage, error, handleSubmit } = useChatInput(chat, follow)
  const [emojiOpen, setEmojiOpen] = useState(false)
  const emojiRef = useRef<HTMLDivElement>(null)

  // 이모지 목록은 밖을 누르거나 Esc로 닫는다
  useEffect(() => {
    if (!emojiOpen) return
    function closeOnOutside(e: MouseEvent) {
      if (!emojiRef.current?.contains(e.target as Node)) setEmojiOpen(false)
    }
    function closeOnEscape(e: KeyboardEvent) {
      if (e.key === 'Escape') setEmojiOpen(false)
    }
    document.addEventListener('mousedown', closeOnOutside)
    document.addEventListener('keydown', closeOnEscape)
    return () => {
      document.removeEventListener('mousedown', closeOnOutside)
      document.removeEventListener('keydown', closeOnEscape)
    }
  }, [emojiOpen])

  function pickEmoji(emoji: string) {
    changeMessage(message + emoji)
    setEmojiOpen(false)
  }

  // 내 채널에서 남의 닉네임을 누르면 활동 제한 창을 연다. 누를 수 없으면 undefined
  function selectAuthor({ memberId, nickname }: ChatMessage | ChatDonationMessage) {
    if (!ownChannel || chat.loginRequired || member.data === undefined) return undefined
    if (memberId === undefined || nickname === undefined || memberId === member.data.id) return undefined
    return () => setRestricting({ memberId, nickname })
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
        {ownChannel && !isAnonymous && !chat.loginRequired && (
          <button
            className={styles.iconButton}
            type="button"
            aria-label="채팅 설정"
            onClick={() => enterAfterTerms('/studio/broadcast/settings#chat-settings')}
          >
            <MoreVerticalIcon className={styles.icon} />
          </button>
        )}
      </div>
      {termsModal}

      {chat.reconnecting && <p className={styles.reconnectNotice} role="status">다시 연결하는 중…</p>}

      <div className={styles.welcome}>
        <p className={styles.welcomeTitle}>채팅방에 오신 것을 환영합니다!</p>
        <p className={styles.welcomeNotice}>
          <MegaphoneIcon className={styles.welcomeIcon} />
          쾌적한 시청 환경을 위해 욕설·비방·도배는 삼가 주세요. 클린 라이브 채팅 문화 만들기에 동참해 주세요.
        </p>
      </div>

      <div className={styles.messages} ref={listRef} onScroll={handleScroll} aria-live="polite">
        {chat.messages.map((item) =>
          item.type === 'CHAT' ? (
            <p className={styles.message} key={item.id ?? item.localKey}>
              {item.nickname && (
                <ChatAuthor nickname={item.nickname} badge={item.badge} onSelect={selectAuthor(item)} />
              )}
              <span>{item.text}</span>
            </p>
          ) : item.type === 'DONATION' ? (
            <ChatDonation {...item} onSelect={selectAuthor(item)} key={item.id ?? item.localKey} />
          ) : (
            <p className={styles.notice} role="status" key={item.localKey}>
              {item.message}
            </p>
          ),
        )}
      </div>

      {isAnonymous || chat.loginRequired ? (
        <>
          <p className={styles.loginPrompt}>
            <Link className={styles.loginLink} to="/login">로그인하고 채팅에 참여하세요</Link>
          </p>
          {/* 비로그인이 누르면 로그인 화면으로 간다(DonateButton). 회원 조회 중에는 그리지 않는다 —
              조회가 끝나 입력칸으로 바뀌면 이 버튼으로 연 팝업이 함께 사라진다 */}
          {!member.isPending && (
            <div className={styles.guestBar}>
              <DonateButton className={styles.donate} channelId={channelId} live={live}>
                <CoinIcon className={styles.icon} />
                후원하기
              </DonateButton>
            </div>
          )}
        </>
      ) : (
        // 입력칸만 form으로 감싼다. 후원하기(팝업 안에 자기 form이 있다)가 form 안에 들어가면
        // form 안의 form이 되어 팝업 제출이 페이지를 새로 연다. 채팅 버튼은 form 속성으로 이 form을 보낸다
        <div className={styles.form}>
          {error && <p className={styles.inputError} role="alert">{error}</p>}
          <form id={chatFormId} className={styles.inputBox} onSubmit={handleSubmit}>
            <input
              className={styles.input}
              value={message}
              onChange={(e) => changeMessage(e.target.value)}
              placeholder="채팅을 입력해주세요"
              aria-label="채팅 입력"
            />
            <div className={styles.emoji} ref={emojiRef}>
              <button
                className={styles.iconButton}
                type="button"
                aria-label="이모티콘"
                aria-expanded={emojiOpen}
                onClick={() => setEmojiOpen((open) => !open)}
              >
                <SmileIcon className={styles.icon} />
              </button>
              {emojiOpen && (
                <div className={styles.emojiList} role="group" aria-label="이모지 목록">
                  {EMOJIS.map((emoji) => (
                    <button key={emoji} className={styles.emojiItem} type="button" onClick={() => pickEmoji(emoji)}>
                      {emoji}
                    </button>
                  ))}
                </div>
              )}
            </div>
          </form>
          <div className={styles.bar}>
            <DonateButton className={styles.donate} channelId={channelId} live={live}>
              <CoinIcon className={styles.icon} />
              후원하기
            </DonateButton>
            <button className={styles.send} type="submit" form={chatFormId}>
              채팅
            </button>
          </div>
        </div>
      )}
      {restricting && <RestrictMemberModal {...restricting} onClose={() => setRestricting(null)} />}
    </aside>
  )
}

export default ChatPanel
