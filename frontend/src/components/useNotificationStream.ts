import type { NewNotification } from '../api/notifications.ts'

interface Handlers {
  onNotification(item: NewNotification): void
  readUnread(): Promise<void>
}

export function useNotificationStream(_handlers: Handlers): void {
  throw new Error('not implemented')
}
