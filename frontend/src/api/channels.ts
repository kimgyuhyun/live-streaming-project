import type { Category } from './categories.ts'
import { api } from './client.ts'

export type ChannelImageKind = 'profile' | 'preview' | 'banner'

// 올린 이미지의 이름(#177). 올린 것이 없으면 null. 주소는 channelImageUrl이 만든다
export type ChannelImages = Record<ChannelImageKind, string | null>

// live는 방송 중 여부(진행 중 방송이 있으면 true). title은 방송 제목, 정한 적 없으면 "{name}의 방송".
// demo는 운영자가 데모 표시를 붙인 채널이면 true. followerCount는 그 채널을 팔로우한 회원 수(#37).
// viewerCount는 지금 시청자 수(#39). 방송 중이 아니면 0
export type ReplaySetting = 'AUTO' | 'REVIEW' | 'NONE'

export interface ChannelResponse {
  replaySetting?: ReplaySetting
  id: number
  name: string
  description: string
  live: boolean
  title: string
  demo: boolean
  followerCount: number
  viewerCount: number
  category: Category | null
  tags: string[]
  links: string[]
  images: ChannelImages
}

export interface UpdateChannelRequest {
  name: string
  description: string
}

// 없는 채널이면 404(ApiError). 로그인하지 않아도 볼 수 있다
export function fetchChannel(channelId: number): Promise<ChannelResponse> {
  return api<ChannelResponse>(`/channels/${channelId}`)
}

// 스튜디오용 내 채널. 스트리머가 아니면 403
export function fetchMyChannel(): Promise<ChannelResponse> {
  return api<ChannelResponse>('/studio/channel')
}

// 이름 2~20자·소개 0~200자가 아니면 400, 내 채널이 아니면 403
export function updateChannel(channelId: number, req: UpdateChannelRequest): Promise<ChannelResponse> {
  return api<ChannelResponse>(`/channels/${channelId}`, { method: 'PUT', body: JSON.stringify(req) })
}

// 스튜디오에서 내 채널의 방송 제목을 바꾼다. 1~50자(공백만은 안 됨)가 아니면 400
export function updateTitle(title: string): Promise<ChannelResponse> {
  return api<ChannelResponse>('/studio/title', { method: 'PUT', body: JSON.stringify({ title }) })
}

export function updateTags(tags: string[]): Promise<ChannelResponse> {
  return api<ChannelResponse>('/studio/tags', { method: 'PUT', body: JSON.stringify({ tags }) })
}

export function updateLinks(links: string[]): Promise<ChannelResponse> {
  return api<ChannelResponse>('/studio/links', { method: 'PUT', body: JSON.stringify({ links }) })
}

// 올릴 JPEG를 보낸다(#177). 형식·크기가 틀리면 400, 너무 크면 413, 너무 자주 올리면 429, 저장할 수 없으면 503
export function uploadChannelImage(kind: ChannelImageKind, image: Blob): Promise<ChannelResponse> {
  return api<ChannelResponse>(`/studio/images/${kind}`, {
    method: 'PUT',
    headers: { 'Content-Type': 'image/jpeg' },
    body: image,
  })
}

// 올린 것이 없어도 200
export function deleteChannelImage(kind: ChannelImageKind): Promise<ChannelResponse> {
  return api<ChannelResponse>(`/studio/images/${kind}`, { method: 'DELETE' })
}

export function saveReplaySetting(setting: ReplaySetting): Promise<ChannelResponse> {
  return api<ChannelResponse>('/studio/replay-setting', { method: 'PUT', body: JSON.stringify({ setting }) })
}
