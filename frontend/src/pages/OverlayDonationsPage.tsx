import { useEffect, useRef, useState } from 'react'
import { useParams } from 'react-router'
import type { DonationAlertSettings } from '../api/donationAlertSettings.ts'
import { useChat, type ChatDonationMessage, type ChatMessage } from '../components/useChat.ts'
import styles from './Overlay.module.css'
import { DEFAULT_ALERT_SETTINGS, fetchPlaybackSettings, useTransparentPage } from './overlay.ts'

// 후원 알림 하나를 띄워 두는 시간
export const DONATION_ALERT_MS = 5000

function isDonation(message: ChatMessage | ChatDonationMessage): message is ChatDonationMessage {
  return message.type === 'DONATION'
}

// OBS 브라우저 소스용 후원 알림(/overlay/{채널ID}/donations). 채팅방의 후원 메시지(#75)만 골라
// 들어온 순서대로 하나씩 DONATION_ALERT_MS 동안 보여 준다. 채팅은 지난 기록을 다시 보내지 않아 재연결해도 겹치지 않는다
function OverlayDonationsPage() {
  const channelId = Number(useParams().channelId)
  const { messages, hides } = useChat(channelId)
  useTransparentPage()
  // 채팅 목록은 최근 200개만 남기므로 위치가 아니라 메시지 객체로 본 것을 가린다
  const seen = useRef(new WeakSet<object>())
  const audio = useRef<{ context: AudioContext; nextToneAt: number } | null>(null)
  const [queue, setQueue] = useState<ChatDonationMessage[]>([])

  useEffect(() => () => {
    const context = audio.current?.context
    audio.current = null
    if (context) void context.close().catch(() => {})
  }, [])

  useEffect(() => {
    const fresh = messages.filter((message) => !seen.current.has(message))
    for (const message of fresh) seen.current.add(message)
    const donations = fresh.filter(isDonation)
    // messages에 남은 후원은 모두 HIDE 뒤에 온 것이다. 기다리던 것에서만 빼고 나서 더한다
    const freshHides = hides.filter((hide) => !seen.current.has(hide))
    for (const hide of freshHides) seen.current.add(hide)
    if (donations.length === 0 && freshHides.length === 0) return
    setQueue((waiting) => [
      ...waiting.filter((donation) => !freshHides.some((hide) => hide.memberId === donation.memberId)),
      ...donations,
    ])
  }, [messages, hides])

  const current = queue[0]
  useEffect(() => {
    if (!current) return
    let soundHandled = false

    function handleSound(settings: DonationAlertSettings) {
      if (soundHandled) return
      soundHandled = true
      if (!settings.soundEnabled || typeof AudioContext === 'undefined') return
      try {
        const playback = audio.current ?? (audio.current = { context: new AudioContext(), nextToneAt: 0 })
        playback.nextToneAt = playTone(playback.context, settings.soundVolume / 100, playback.nextToneAt)
      } catch {
        // 오디오 장치를 사용할 수 없어도 후원 화면은 그대로 표시한다.
      }
    }

    const timer = window.setTimeout(() => {
      handleSound(DEFAULT_ALERT_SETTINGS)
      setQueue((waiting) => waiting.filter((donation) => donation !== current))
    }, DONATION_ALERT_MS)
    void fetchPlaybackSettings(channelId).then(handleSound)

    return () => {
      soundHandled = true
      window.clearTimeout(timer)
    }
  }, [channelId, current])

  if (!current) return null

  return (
    <div className={styles.alertStage}>
      <div className={styles.alert} role="status">
        <DonationArt className={styles.alertArt} />
        <p className={styles.alertText}>
          <strong className={styles.alertTitle}>
            {current.nickname}님이 {current.amount.toLocaleString('ko-KR')}P 후원
          </strong>
          {current.text && <span className={styles.alertMessage}>{current.text}</span>}
        </p>
      </div>
    </div>
  )
}

function playTone(context: AudioContext, volume: number, nextToneAt: number): number {
  const oscillator = context.createOscillator()
  const gain = context.createGain()
  const startAt = Math.max(context.currentTime, nextToneAt)
  const endAt = startAt + 0.22
  oscillator.frequency.value = 660
  gain.gain.value = volume
  oscillator.connect(gain)
  gain.connect(context.destination)
  oscillator.start(startAt)
  oscillator.stop(endAt)
  oscillator.onended = () => {
    oscillator.disconnect()
    gain.disconnect()
  }
  if (context.state === 'suspended') void context.resume().catch(() => {})
  return endAt
}

// 후원 알림 그림: 반짝이는 동전. 색은 테마 변수를 따른다
function DonationArt({ className }: { className?: string }) {
  return (
    <svg className={className} viewBox="0 0 96 96" aria-hidden="true">
      <circle cx="48" cy="52" r="30" fill="var(--color-primary)" />
      <circle cx="48" cy="52" r="22" fill="none" stroke="var(--color-primary-text)" strokeWidth="4" opacity="0.6" />
      <path
        d="M48 38v28M40 44c0-4 4-6 8-6s8 2 8 6-4 6-8 6-8 2-8 6 4 6 8 6 8-2 8-6"
        fill="none"
        stroke="var(--color-primary-text)"
        strokeWidth="4"
        strokeLinecap="round"
      />
      <path d="M78 14l3 7 7 3-7 3-3 7-3-7-7-3 7-3z" fill="var(--color-primary-text)" />
      <path d="M16 20l2 4 4 2-4 2-2 4-2-4-4-2 4-2z" fill="var(--color-primary-text)" />
    </svg>
  )
}

export default OverlayDonationsPage
