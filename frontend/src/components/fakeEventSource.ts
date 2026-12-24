import type { NewNotification } from '../api/notifications.ts'

// jsdom에는 EventSource가 없다. vi.stubGlobal('EventSource', FakeEventSource)로 쓰는 테스트용 가짜.
// autoOpen이면 만든 직후 열린다
export class FakeEventSource {
  static readonly CONNECTING = 0
  static readonly OPEN = 1
  static readonly CLOSED = 2
  static instances: FakeEventSource[] = []
  static autoOpen = true
  readonly url: string
  readyState: number = FakeEventSource.CONNECTING
  private readonly listeners = new Map<string, Array<(event: { data: string }) => void>>()

  static reset() {
    FakeEventSource.instances = []
    FakeEventSource.autoOpen = true
  }

  static latest(): FakeEventSource {
    return FakeEventSource.instances[FakeEventSource.instances.length - 1]
  }

  constructor(url: string) {
    this.url = url
    FakeEventSource.instances.push(this)
    if (FakeEventSource.autoOpen) {
      queueMicrotask(() => {
        if (this.readyState === FakeEventSource.CONNECTING) this.open()
      })
    }
  }

  addEventListener(type: string, listener: (event: { data: string }) => void) {
    this.listeners.set(type, [...(this.listeners.get(type) ?? []), listener])
  }

  close() {
    this.readyState = FakeEventSource.CLOSED
  }

  open() {
    this.readyState = FakeEventSource.OPEN
    this.emit('open')
  }

  // 연결이 끊겨 브라우저가 스스로 다시 붙는 중
  drop() {
    this.readyState = FakeEventSource.CONNECTING
    this.emit('error')
  }

  // 오류 응답을 받아 브라우저가 그만둠
  reject() {
    this.readyState = FakeEventSource.CLOSED
    this.emit('error')
  }

  receive(item: NewNotification) {
    this.emit('notification', JSON.stringify(item))
  }

  private emit(type: string, data = '') {
    for (const listener of this.listeners.get(type) ?? []) listener({ data })
  }
}
