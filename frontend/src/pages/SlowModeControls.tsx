import type { SlowMode } from '../api/chatSettings.ts'
import styles from './StudioBroadcastPage.module.css'
import parts from './StudioSettingsPage.module.css'
import type { SettingsControls } from './useChatSettings.ts'

export default function SlowModeControls({ settings }: { settings: SettingsControls }) {
  if (!settings.settings) return null
  const { slowModeEnabled, slowModeSeconds } = settings.settings
  return (
    <div className={parts.inline}>
      <select
        className={styles.select}
        aria-label="저속 모드 간격"
        value={slowModeSeconds}
        disabled={settings.saving}
        onChange={e => settings.setSlowMode({
          slowModeEnabled,
          slowModeSeconds: Number(e.target.value) as SlowMode['slowModeSeconds'],
        })}
      >
        {[3, 5, 10, 30, 60].map(seconds => <option key={seconds} value={seconds}>{seconds}초</option>)}
      </select>
      <input
        className={parts.switch}
        type="checkbox"
        role="switch"
        aria-label="저속 모드"
        checked={slowModeEnabled}
        disabled={settings.saving}
        onChange={e => settings.setSlowMode({ slowModeEnabled: e.target.checked, slowModeSeconds })}
      />
    </div>
  )
}
