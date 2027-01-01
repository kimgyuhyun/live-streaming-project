// jsdom에는 ResizeObserver가 없다. 배치를 계산하지 않아 크기가 바뀔 일도 없으므로 아무것도 하지 않는다
globalThis.ResizeObserver ??= class {
  observe() {}
  unobserve() {}
  disconnect() {}
}
