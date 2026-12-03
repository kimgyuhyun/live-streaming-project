import { useId, useState } from 'react'
import { TTS_RATES, type TtsRate } from './overlay.ts'
import styles from './StudioSettingsPage.module.css'

const RATE_LABELS: { value: TtsRate; label: string }[] = [
  { value: 'normal', label: '보통' },
  { value: 'fast', label: '빠름' },
  { value: 'faster', label: '매우빠름' },
]

const PREVIEW_TEXT = '시청자님이 1,000P 후원했습니다. 오늘 방송도 재밌어요!'

// 스튜디오 > 방송 관리 > 알림의 후원 알림 설정(알림 소리·TTS). 미리듣기는 브라우저 내장 음성으로 읽는다
function DonationAlertSettings() {
  const titleId = useId()
  const rateId = useId()
  const [sound, setSound] = useState(true)
  const [soundVolume, setSoundVolume] = useState(70)
  const [tts, setTts] = useState(true)
  const [ttsVolume, setTtsVolume] = useState(70)
  const [rate, setRate] = useState<TtsRate>('normal')

  function preview() {
    const utterance = new SpeechSynthesisUtterance(PREVIEW_TEXT)
    utterance.lang = 'ko-KR'
    utterance.volume = ttsVolume / 100
    utterance.rate = TTS_RATES[rate]
    speechSynthesis.cancel()
    speechSynthesis.speak(utterance)
  }

  return (
    <section className={styles.section} aria-labelledby={titleId}>
      <h2 id={titleId} className={styles.sectionTitle}>
        후원 알림 설정
      </h2>
      <div className={styles.card}>
        <SwitchRow label="알림 소리" checked={sound} onChange={setSound} />
        <VolumeRow label="알림 소리 볼륨" value={soundVolume} disabled={!sound} onChange={setSoundVolume} />
        <SwitchRow label="TTS" checked={tts} onChange={setTts} />
        <VolumeRow label="TTS 볼륨" value={ttsVolume} disabled={!tts} onChange={setTtsVolume} />
        <div className={styles.row}>
          <span id={rateId} className={styles.label}>
            TTS 속도
          </span>
          <div className={styles.inline}>
            <div className={styles.choices} role="radiogroup" aria-labelledby={rateId}>
              {RATE_LABELS.map(({ value, label }) => (
                <label key={value} className={styles.choice}>
                  <input
                    type="radio"
                    name="tts-rate"
                    checked={rate === value}
                    disabled={!tts}
                    onChange={() => setRate(value)}
                  />
                  {label}
                </label>
              ))}
            </div>
            <button className={styles.secondaryButton} type="button" disabled={!tts} onClick={preview}>
              미리듣기
            </button>
          </div>
        </div>
      </div>
    </section>
  )
}

function SwitchRow({ label, checked, onChange }: { label: string; checked: boolean; onChange: (on: boolean) => void }) {
  return (
    <div className={styles.row}>
      <span className={styles.label}>{label}</span>
      <div>
        <input
          className={styles.switch}
          type="checkbox"
          role="switch"
          aria-label={label}
          checked={checked}
          onChange={(e) => onChange(e.target.checked)}
        />
      </div>
    </div>
  )
}

type VolumeProps = { label: string; value: number; disabled: boolean; onChange: (value: number) => void }

function VolumeRow({ label, value, disabled, onChange }: VolumeProps) {
  return (
    <div className={styles.row}>
      <span className={styles.label}>{label}</span>
      <div className={styles.inline}>
        <input
          className={`${styles.range} ${styles.grow}`}
          type="range"
          min={0}
          max={100}
          step={1}
          value={value}
          disabled={disabled}
          aria-label={label}
          onChange={(e) => onChange(Number(e.target.value))}
        />
        <span className={styles.accent}>{value}%</span>
      </div>
    </div>
  )
}

export default DonationAlertSettings
