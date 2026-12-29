import tip from '../styles/tooltip.module.css'
import styles from './HelpTip.module.css'
import { HelpIcon } from './icons.tsx'

// 이름 옆 작은 ? 버튼. 마우스를 올리거나 포커스하면 설명이 뜬다
// 오른쪽 끝에 있으면 align="end"로 설명이 칸 밖으로 나가지 않게 한다
function HelpTip({ label, text, align = 'start' }: { label: string; text: string; align?: 'start' | 'end' }) {
  return (
    <button
      className={`${styles.button} ${tip.tooltip} ${align === 'end' ? tip.alignEnd : tip.alignStart} ${tip.wrap}`}
      type="button"
      aria-label={`${label} 설명: ${text}`}
      data-tooltip={text}
    >
      <HelpIcon className={styles.icon} />
    </button>
  )
}

export default HelpTip
