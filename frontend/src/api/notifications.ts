export interface NotificationItem {
  broadcastId: number
  channelId: number
  channelName: string
  title: string
  startedAt: string
  readAt: string | null
}

export interface NotificationPage {
  items: NotificationItem[]
  hasMore: boolean
  unreadBroadcastIds: number[]
}

export interface UnreadResponse {
  broadcastIds: number[]
}

export interface ReadResponse {
  readAt: string | null
}

export async function fetchNotifications(before?: number): Promise<NotificationPage> {
  throw new Error('not implemented')
}

export async function fetchUnreadNotifications(): Promise<UnreadResponse> {
  throw new Error('not implemented')
}

export async function markNotificationsRead(broadcastIds: number[]): Promise<ReadResponse> {
  throw new Error('not implemented')
}
