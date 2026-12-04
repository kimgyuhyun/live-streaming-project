// 예시 데이터. 채널 커뮤니티 글과 그 목록 API가 아직 없어 팔로잉 화면의 "최근 소식" 모양을 보이려고 넣었다.
// 커뮤니티 API가 생기면 이 파일을 지우고 API 응답으로 바꾼다
export interface PostSummary {
  id: number
  channelName: string
  body: string
  publishedAt: string
  likes: number
  comments: number
  // 글에 붙은 그림이 있으면 오른쪽에 작은 그림 자리를 그린다
  hasImage: boolean
}

export const SAMPLE_POSTS: PostSummary[] = [
  { id: 1, channelName: '데모채널', body: '안녕하세요, 시청자 여러분!\n\n오늘 저녁 8시에 저지연 HLS 지연 시간 재 보기 2편 방송합니다. 지난번보다 키프레임을 줄여 볼게요.', publishedAt: '2026-12-02', likes: 154, comments: 90, hasImage: true },
  { id: 2, channelName: '데모채널', body: '지난 방송에서 질문 주신 OBS 설정을 정리했습니다. 출력 탭의 키프레임 간격과 비트레이트를 확인해 주세요.', publishedAt: '2026-11-29', likes: 194, comments: 172, hasImage: true },
  { id: 3, channelName: '데모채널', body: '오늘도 라이브 방송에 귀한 발걸음을 해 주시고, 소중한 시간을 함께해 주셔서 감사합니다.', publishedAt: '2026-11-28', likes: 105, comments: 44, hasImage: false },
  { id: 4, channelName: '데모채널', body: '안녕하세요, 시청자 여러분!\n\n이번 주 방송 일정입니다. 화·목·토 저녁 8시에 찾아올게요.', publishedAt: '2026-11-28', likes: 203, comments: 168, hasImage: true },
  { id: 5, channelName: '데모채널', body: '어제 첫 라이브에 함께해 주신 모든 분께 감사드립니다. 낯선 곳까지 찾아와 자리를 빛내 주셔서 힘이 났어요.', publishedAt: '2026-11-26', likes: 199, comments: 115, hasImage: false },
]
