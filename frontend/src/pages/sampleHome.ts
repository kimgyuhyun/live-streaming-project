// 메인 화면·사이드바의 카테고리 예시 데이터. 카테고리별 시청자 수·방송 수 API가 아직 없어 모양을 보이려고 넣었다
export interface CategorySummary {
  name: string
  viewers: number
  liveCount: number
}

export const SAMPLE_CATEGORIES: CategorySummary[] = [
  { name: 'talk', viewers: 10240, liveCount: 240 },
  { name: '게임', viewers: 28310, liveCount: 171 },
  { name: '음악', viewers: 5147, liveCount: 124 },
  { name: '그림', viewers: 1075, liveCount: 68 },
  { name: '운동', viewers: 5849, liveCount: 75 },
  { name: '공부', viewers: 15120, liveCount: 131 },
  { name: '요리', viewers: 1, liveCount: 1 },
]

// 9088 → "9,088명", 10240 → "1만명", 28310 → "2.8만명"
export function formatViewers(n: number): string {
  if (n >= 10000) return `${Number((n / 10000).toFixed(1))}만명`
  return `${n.toLocaleString('ko-KR')}명`
}
