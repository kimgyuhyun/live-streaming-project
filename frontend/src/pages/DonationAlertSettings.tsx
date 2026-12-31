import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useId, useState } from 'react'
import { errorMessage } from '../api/client.ts'
import { fetchAlertSettings, saveAlertSettings, type DonationAlertSettings as Settings } from '../api/donationAlertSettings.ts'
import { donationUtterance, supportsSpeech } from './overlay.ts'
import styles from './StudioSettingsPage.module.css'

const RATE_LABELS: { value: Settings['ttsRate']; label: string }[] = [
  { value: 'NORMAL', label: '보통' },
  { value: 'FAST', label: '빠름' },
  { value: 'FASTER', label: '매우빠름' },
]

const PREVIEW_TEXT = '시청자님이 1,000P 후원했습니다. 오늘 방송도 재밌어요!'

// 스튜디오 > 방송 관리 > 알림의 후원 알림 설정(알림 소리·TTS). 미리듣기는 브라우저 내장 음성으로 읽는다
function DonationAlertSettings({ channelId }: { channelId: number }) {
  const titleId = useId()
  const rateId = useId()
  const queryClient = useQueryClient()
  const queryKey = ['donationAlertSettings', channelId]
  const query = useQuery({ queryKey, queryFn: () => fetchAlertSettings(channelId) })
  const [draft, setDraft] = useState<Settings | null>(null)
  const mutation = useMutation({
    mutationFn: (settings: Settings) => saveAlertSettings(settings),
    async onSuccess(saved, submitted) {
      await queryClient.cancelQueries({ queryKey, exact: true })
      queryClient.setQueryData(queryKey, saved)
      setDraft((current) => current === submitted ? null : current)
    },
  })
  if (query.isPending) return null
  // 다시 조회하다 실패하면 받아 둔 값으로 계속 보인다. 화면을 없애면 고치던 설정을 저장할 수 없다
  if (!query.data) return <p role="alert">{errorMessage(query.error)}</p>
  const settings = draft ?? query.data
  const { soundEnabled, soundVolume, ttsEnabled, ttsVolume, ttsRate } = settings

  function change(patch: Partial<Settings>) {
    setDraft({ ...settings, ...patch })
    if (!mutation.isPending) mutation.reset()
  }

  function preview() {
    speechSynthesis.cancel()
    speechSynthesis.speak(donationUtterance(PREVIEW_TEXT, settings))
  }

  return (
    <section className={styles.section} aria-labelledby={titleId}>
      <h2 id={titleId} className={styles.sectionTitle}>
        후원 알림 설정
      </h2>
      <div className={styles.card}>
        <SwitchRow label="알림 소리" checked={soundEnabled} onChange={(value) => change({ soundEnabled: value })} />
        <VolumeRow label="알림 소리 볼륨" value={soundVolume} disabled={!soundEnabled} onChange={(value) => change({ soundVolume: value })} />
        <SwitchRow label="TTS" checked={ttsEnabled} onChange={(value) => change({ ttsEnabled: value })} />
        <VolumeRow label="TTS 볼륨" value={ttsVolume} disabled={!ttsEnabled} onChange={(value) => change({ ttsVolume: value })} />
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
                    checked={ttsRate === value}
                    disabled={!ttsEnabled}
                    onChange={() => change({ ttsRate: value })}
                  />
                  {label}
                </label>
              ))}
            </div>
            <button className={styles.secondaryButton} type="button" disabled={!ttsEnabled || !supportsSpeech()} onClick={preview}>
              미리듣기
            </button>
          </div>
        </div>
        <div className={styles.row}>
          <div className={styles.inline}>
            <button className={styles.primaryButton} type="button" disabled={mutation.isPending} onClick={() => mutation.mutate(settings)}>
              저장
            </button>
            {mutation.isSuccess && <p className={styles.status} role="status">저장했습니다</p>}
            {mutation.isError && <p className={styles.error} role="alert">{errorMessage(mutation.error)}</p>}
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
