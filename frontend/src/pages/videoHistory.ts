// 재생 화면을 떠나도 같은 회원의 삭제는 앞선 위치 저장이 끝난 뒤 실행한다.
const pending = new Map<number, Promise<void>>()

export function writeHistory(memberId: number, write: () => Promise<void>): Promise<void> {
  const previous = pending.get(memberId)
  const next = (previous ? previous.then(write, write) : write()).finally(() => {
    if (pending.get(memberId) === next) pending.delete(memberId)
  })
  pending.set(memberId, next)
  return next
}
