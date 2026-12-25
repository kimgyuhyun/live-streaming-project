import { useState } from 'react'
import styles from './ChannelBanner.module.css'
import { channelImageUrl } from './channelImageUrl.ts'

// 채널 배너(#177). 올린 것이 없거나 읽지 못하면 자리도 차지하지 않는다
function ChannelBanner({ image }: { image: string | null | undefined }) {
  const [failed, setFailed] = useState<string | null>(null)

  if (!image || image === failed) return null
  return (
    <img className={styles.banner} src={channelImageUrl(image)} alt="채널 배너" onError={() => setFailed(image)} />
  )
}

export default ChannelBanner
