import type { QueryClient } from '@tanstack/react-query'
import type { ChannelResponse } from '../api/channels.ts'

// 저장 응답에서 이번에 바꾼 것만 내 채널 캐시에 옮긴다. 응답이 늦게 오면 나머지는 그 사이 바뀌었을 수 있다.
export async function putInMyChannel(
  queryClient: QueryClient,
  channelId: number,
  changed: (current: ChannelResponse) => Partial<ChannelResponse>,
): Promise<void> {
  // 저장 전에 보낸 조회가 늦게 와서 옛 값으로 되돌리지 않게 먼저 끊는다
  await queryClient.cancelQueries({ queryKey: ['myChannel'] })
  queryClient.setQueriesData<ChannelResponse>({ queryKey: ['myChannel'] }, (current) =>
    current?.id === channelId ? { ...current, ...changed(current) } : current,
  )
  // 위에서 끊은 조회를 다시 한다. 다른 화면에 있을 때도 읽어 둔다
  void queryClient.invalidateQueries({ queryKey: ['myChannel'], refetchType: 'all' })
}
