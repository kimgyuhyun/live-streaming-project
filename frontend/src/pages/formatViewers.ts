// 9088 → "9,088명", 10240 → "1만명", 28310 → "2.8만명"
export function formatViewers(n: number): string {
  if (n >= 10000) return `${Number((n / 10000).toFixed(1))}만명`
  return `${n.toLocaleString('ko-KR')}명`
}
