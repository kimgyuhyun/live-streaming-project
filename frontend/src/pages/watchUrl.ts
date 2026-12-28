const VIEWER_NUMBER_KEY = 'viewer-number'
const NUMBER = /^[A-Za-z0-9_-]{22}$/

// 무작위 16바이트를 URL에 안전한 22자로. randomUUID와 달리 HTTPS가 아닌 주소에서도 쓸 수 있다
function newNumber(): string {
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  return btoa(String.fromCharCode(...bytes)).replaceAll('+', '-').replaceAll('/', '_').replace(/=+$/, '')
}

// 브라우저마다 하나. 저장소가 막혀 있으면 저장하지 못한 새 번호를 쓴다 — 통계 때문에 영상이 멈추지 않게 한다
export function viewerNumber(): string {
  try {
    const stored = localStorage.getItem(VIEWER_NUMBER_KEY)
    if (stored !== null && NUMBER.test(stored)) return stored
    const created = newNumber()
    localStorage.setItem(VIEWER_NUMBER_KEY, created)
    return created
  } catch {
    return newNumber()
  }
}

// 시청 주소에 브라우저 번호(v)와 새 재생 번호(p)를 붙인다(PRD viewer V9).
// 부를 때마다 p가 바뀌므로 영상을 새로 열 때만 부른다
export function watchUrl(src: string): string {
  return `${src}?v=${viewerNumber()}&p=${newNumber()}`
}
