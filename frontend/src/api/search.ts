export type ChannelSearchItem = {
  channelId: number
  name: string
  followerCount: number
  live: boolean
}

export type ChannelSearchPage = {
  items: ChannelSearchItem[]
  hasMore: boolean
}

export function fetchChannelSearch(_q: string, _offset: number, _signal?: AbortSignal): Promise<ChannelSearchPage> {
  throw new Error('not implemented')
}
