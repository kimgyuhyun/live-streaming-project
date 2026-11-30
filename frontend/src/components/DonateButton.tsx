import type { ButtonHTMLAttributes, ReactElement } from 'react'

type Props = {
  channelId: number
  live: boolean
} & Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'type' | 'onClick' | 'disabled'>

// 채팅 칸과 접힌 채팅 옆의 후원 버튼(#73). 비로그인이면 로그인 화면, 내 채널이면 그리지 않고, 오프라인이면 막는다
function DonateButton({ channelId, live }: Props): ReactElement | null {
  void channelId
  void live
  throw new Error('not implemented')
}

export default DonateButton
