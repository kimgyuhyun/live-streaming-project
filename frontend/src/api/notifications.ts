import { api } from './client.ts'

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

export function fetchNotifications(before?: number): Promise<NotificationPage> {
  return api<NotificationPage>(`/me/notifications${before === undefined ? '' : '?before=' + before}`)
}

export function fetchUnreadNotifications(): Promise<UnreadResponse> {
  return api<UnreadResponse>('/me/notifications/unread')
}

export function markNotificationsRead(broadcastIds: number[]): Promise<ReadResponse> {
  return api<ReadResponse>('/me/notifications/read', {
    method: 'PUT',
    body: JSON.stringify({ broadcastIds }),
  })
}
