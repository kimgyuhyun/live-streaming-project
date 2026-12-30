import { useEffect, useRef } from 'react'
import { useLocation, useOutletContext } from 'react-router'
import type { MemberResponse } from '../api/members.ts'
import HelpTip from '../components/HelpTip.tsx'
import BannedWords from './BannedWords.tsx'
import SlowModeControls from './SlowModeControls.tsx'
import styles from './StudioSettingsPage.module.css'
import { AUDIENCES, useChatSettings } from './useChatSettings.ts'

function ChatSettingsSections() {
  const { id } = useOutletContext<MemberResponse>()
  const controls = useChatSettings(id)
  const section = useRef<HTMLElement>(null)
  const { hash } = useLocation()
  const ready = !!controls.settings || !!controls.error
  useEffect(() => {
    if (hash === '#chat-settings' && ready) section.current?.scrollIntoView({ block: 'center' })
  }, [hash, ready])
  return (
    <section id="chat-settings" ref={section} className={styles.section} aria-label="채팅 설정">
      <h2 className={styles.sectionTitle}>채팅 설정</h2>
      {controls.error && <p role="alert" className={styles.error}>{controls.error}</p>}
      {controls.settings && (
        <div className={styles.card}>
          <div className={styles.row}>
            <span className={styles.label} id="chat-audience">참여 범위</span>
            <div className={styles.choices} role="radiogroup" aria-labelledby="chat-audience">
              {AUDIENCES.map(({ value, label }) => (
                <label key={value} className={styles.choice}>
                  <input
                    type="radio"
                    name="chat-audience"
                    checked={controls.settings?.audience === value}
                    disabled={controls.saving}
                    onChange={() => controls.setAudience(value)}
                  />
                  {label}
                </label>
              ))}
            </div>
          </div>
          <div className={styles.row}>
            <span className={styles.label}>
              저속 모드
              <HelpTip label="저속 모드" text="시청자가 정해진 간격마다 한 번씩만 채팅할 수 있습니다" />
            </span>
            <SlowModeControls settings={controls} />
          </div>
          <BannedWords key={id} memberId={id} />
        </div>
      )}
    </section>
  )
}

export default ChatSettingsSections
