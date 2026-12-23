import { useMutation, useMutationState, useQuery, useQueryClient } from '@tanstack/react-query'
import { fetchChatSettings, updateAudience, updateSlowMode, type Audience, type SlowMode } from '../api/chatSettings.ts'
import { errorMessage } from '../api/client.ts'

export const AUDIENCES = [
  { value: 'ALL', label: '모든 시청자' },
  { value: 'FOLLOWERS', label: '팔로워 전용' },
] as const

export function useChatSettings(memberId: number) {
  const client = useQueryClient()
  const queryKey = ['chatSettings', memberId] as const
  const query = useQuery({ queryKey, queryFn: fetchChatSettings })
  const latestSave = useMutationState({ filters: { mutationKey: queryKey } }).at(-1)
  const save = useMutation({
    mutationKey: queryKey,
    mutationFn: (change: Audience | SlowMode) =>
      typeof change === 'string' ? updateAudience(change) : updateSlowMode(change),
    onSuccess: async settings => {
      await client.cancelQueries({ queryKey })
      client.setQueryData(queryKey, settings)
    },
  })
  // 저장 응답으로만 표시값을 바꾸므로 실패하면 직전 값이 유지된다.
  const failure = latestSave?.error ?? query.error
  return {
    settings: query.data,
    saving: latestSave?.status === 'pending',
    error: failure ? errorMessage(failure) : null,
    setAudience: (audience: Audience) => save.mutate(audience),
    setSlowMode: (mode: SlowMode) => save.mutate(mode),
  }
}

export type SettingsControls = ReturnType<typeof useChatSettings>
