import { useEffect, useRef, useState } from 'react'
import { useParams } from 'react-router'
import { useChat, type ChatDonationMessage } from '../components/useChat.ts'
import { donationSpeech, donationUtterance, fetchPlaybackSettings, supportsSpeech } from './overlay.ts'
import styles from './StudioSettingsPage.module.css'

const SPEECH_TIMEOUT_MS = 30_000

function OverlayTtsPage() {
  const channelId = Number(useParams().channelId)
  const { messages, hides } = useChat(channelId)
  const [started, setStarted] = useState(false)
  const seen = useRef(new WeakSet<object>())
  const [queue, setQueue] = useState<ChatDonationMessage[]>([])

  useEffect(() => {
    const fresh: ChatDonationMessage[] = []
    for (const message of messages) {
      if (seen.current.has(message)) continue
      seen.current.add(message)
      if (started && message.type === 'DONATION') fresh.push(message)
    }
    // messages에 남은 후원은 모두 HIDE 뒤에 온 것이다. 기다리던 것에서만 빼고 나서 더한다
    const freshHides = hides.filter((hide) => !seen.current.has(hide))
    for (const hide of freshHides) seen.current.add(hide)
    if (fresh.length === 0 && freshHides.length === 0) return
    setQueue((waiting) => [
      ...waiting.filter((donation) => !freshHides.some((hide) => hide.memberId === donation.memberId)),
      ...fresh,
    ])
  }, [messages, hides, started])

  const current = queue[0]
  useEffect(() => {
    if (!current) return
    let active = true
    let timeout: number | undefined

    function finish() {
      if (!active) return
      active = false
      window.clearTimeout(timeout)
      setQueue((waiting) => waiting.filter((donation) => donation !== current))
    }

    void fetchPlaybackSettings(channelId).then((settings) => {
      if (!active) return
      if (!settings.ttsEnabled) {
        finish()
        return
      }

      const utterance = donationUtterance(donationSpeech(current), settings)
      utterance.onend = finish
      utterance.onerror = finish
      timeout = window.setTimeout(() => {
        finish()
        speechSynthesis.cancel()
      }, SPEECH_TIMEOUT_MS)
      speechSynthesis.speak(utterance)
    }).catch(finish)

    return () => {
      if (!active) return
      active = false
      window.clearTimeout(timeout)
      if (timeout !== undefined) speechSynthesis.cancel()
    }
  }, [channelId, current])

  function start() {
    speechSynthesis.getVoices()
    setStarted(true)
  }

  return (
    <main className={styles.page}>
      <section className={styles.section}>
        <h1 className={styles.sectionTitle}>TTS 재생 페이지</h1>
        {!supportsSpeech() ? (
          <p>이 브라우저는 음성 읽기를 지원하지 않습니다</p>
        ) : started ? (
          <p role="status">후원이 들어오면 메시지를 읽습니다</p>
        ) : (
          <div><button className={styles.primaryButton} type="button" onClick={start}>시작</button></div>
        )}
      </section>
    </main>
  )
}

export default OverlayTtsPage
