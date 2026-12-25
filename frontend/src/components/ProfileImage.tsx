import { useState } from 'react'
import { channelImageUrl } from './channelImageUrl.ts'
import { UserIcon } from './icons.tsx'

type Props = {
  image: string | null | undefined
  iconClassName: string
  photoClassName: string
}

// 채널의 프로필 이미지(#177). 올린 것이 없거나 읽지 못하면 기본 그림. 크기와 테두리는 쓰는 쪽이 정한다
function ProfileImage({ image, iconClassName, photoClassName }: Props) {
  // 읽지 못한 이름. 이미지를 바꾸면 이름이 바뀌어 다시 읽는다
  const [failed, setFailed] = useState<string | null>(null)

  if (!image || image === failed) return <UserIcon className={iconClassName} />
  return <img className={photoClassName} src={channelImageUrl(image)} alt="" onError={() => setFailed(image)} />
}

export default ProfileImage
