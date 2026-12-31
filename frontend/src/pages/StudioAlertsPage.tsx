import { useQuery } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { fetchMyChannel } from '../api/channels.ts'
import { errorMessage } from '../api/client.ts'
import { EyeClosedIcon, EyeIcon } from '../components/icons.tsx'
import DonationAlertSettings from './DonationAlertSettings.tsx'
import tip from '../styles/tooltip.module.css'
import styles from './StudioSettingsPage.module.css'

const MASK = '•'.repeat(32)

// 스튜디오 > 방송 관리 > 알림. OBS 브라우저 소스에 넣을 오버레이 주소(채팅창, 후원 알림)를 보여 준다.
// 주소에는 채널 ID만 들어간다. 오버레이가 보여 주는 내용은 공개 채팅에 이미 뜨는 것과 같다
function StudioAlertsPage() {
  const channel = useQuery({ queryKey: ['myChannel'], queryFn: fetchMyChannel })

  if (channel.isPending) return null
  // 다시 조회하다 실패하면 받아 둔 값으로 계속 보인다. 화면을 없애면 저장하지 않은 설정이 사라진다
  if (!channel.data) return <p role="alert">{errorMessage(channel.error)}</p>

  const base = `${window.location.origin}/overlay/${channel.data.id}`

  return (
    <div className={styles.page}>
      <h1 className={styles.srOnly}>알림</h1>
      <OverlayUrlSection
        title="채팅창"
        label="채팅창 URL"
        url={`${base}/chat`}
        notes={[
          '채팅창 URL을 추가하면 채팅 내용을 방송 화면에 보여 줄 수 있습니다.',
          '방송 소프트웨어(OBS)의 브라우저 소스에 이 URL을 추가해 주세요.',
          '너비(가로)는 520px에 맞춰져 있습니다.',
        ]}
      />
      <OverlayUrlSection
        title="후원 알림"
        label="후원 알림 URL"
        url={`${base}/donations`}
        notes={[
          '후원 알림 URL을 추가하면 후원이 들어올 때 방송 화면에 알려 줄 수 있습니다.',
          '방송 소프트웨어(OBS)의 브라우저 소스에 이 URL을 추가해 주세요.',
          '후원이 여러 건 들어오면 하나씩 차례로 보여 줍니다.',
        ]}
      />
      <DonationAlertSettings key={channel.data.id} channelId={channel.data.id} />
      <OverlayUrlSection
        title="TTS 재생 페이지"
        label="TTS 재생 페이지"
        url={`${base}/tts`}
        notes={[
          'Chrome에서 페이지를 열고 시작 버튼을 눌러 주세요.',
          '방송 중에는 이 탭을 닫지 마세요.',
          '후원 음성은 OBS의 데스크톱 오디오로 방송에 들어갑니다.',
        ]}
      />
    </div>
  )
}

type SectionProps = {
  title: string
  label: string
  url: string
  notes: string[]
}

// 주소는 가려 두고 눈 버튼으로 보인다(방송 중 화면 공유로 주소가 그대로 노출되지 않게)
function OverlayUrlSection({ title, label, url, notes }: SectionProps) {
  const titleId = useId()
  const [revealed, setRevealed] = useState(false)
  const [copied, setCopied] = useState(false)
  const [copyFailed, setCopyFailed] = useState(false)

  async function copy() {
    try {
      await navigator.clipboard.writeText(url)
      setCopied(true)
      setCopyFailed(false)
    } catch {
      setCopied(false)
      setCopyFailed(true)
    }
  }

  return (
    <section className={styles.section} aria-labelledby={titleId}>
      <h2 id={titleId} className={styles.sectionTitle}>
        {title}
      </h2>
      <div className={styles.card}>
        <div className={styles.row}>
          <span className={styles.label}>{label}</span>
          <div className={styles.control}>
            <div className={styles.inline}>
              <div className={`${styles.keyField} ${styles.grow}`}>
                <code className={styles.keyValue} data-testid="overlay-url">
                  {revealed ? url : MASK}
                </code>
                <button
                  className={`${styles.eyeButton} ${tip.tooltip} ${tip.alignEnd}`}
                  type="button"
                  aria-label={revealed ? `${label} 숨기기` : `${label} 보기`}
                  data-tooltip={revealed ? '숨기기' : '보기'}
                  onClick={() => setRevealed(!revealed)}
                >
                  {revealed ? <EyeIcon className={styles.icon} /> : <EyeClosedIcon className={styles.icon} />}
                </button>
              </div>
              <button className={styles.secondaryButton} type="button" aria-label={`${label} 복사`} onClick={copy}>
                복사
              </button>
              <a
                className={styles.primaryButton}
                href={url}
                target="_blank"
                rel="noreferrer"
                aria-label={`${label} 열기`}
              >
                열기
              </a>
            </div>
            {copied && (
              <p className={styles.status} role="status">
                {label}을 복사했습니다
              </p>
            )}
            {copyFailed && (
              <p className={styles.error} role="alert">
                복사하지 못했습니다. 보기를 눌러 직접 선택해서 복사해 주세요
              </p>
            )}
            <ul className={styles.notes}>
              {notes.map((note) => (
                <li key={note}>{note}</li>
              ))}
            </ul>
          </div>
        </div>
      </div>
    </section>
  )
}

export default StudioAlertsPage
