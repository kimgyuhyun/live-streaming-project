import { useQuery, useQueryClient } from '@tanstack/react-query'
import { changeCategoryFollow, fetchFollowingCategories, type Category } from '../api/categories.ts'
import { ApiError } from '../api/client.ts'
import { fetchMe } from '../api/members.ts'

type Change = {
  category: Category
  selected: boolean
  state: 'saving' | 'confirmed' | 'unknown' | 'rejected'
}
type Changes = Record<number, Change>

async function withTimeout<T>(request: (signal: AbortSignal) => Promise<T>, parent?: AbortSignal) {
  const controller = new AbortController()
  const cancel = () => controller.abort()
  parent?.addEventListener('abort', cancel)
  const timer = setTimeout(cancel, 5000)
  try {
    return await request(controller.signal)
  } finally {
    clearTimeout(timer)
    parent?.removeEventListener('abort', cancel)
  }
}

export function useCategoryFollows() {
  const client = useQueryClient()
  const me = useQuery({ queryKey: ['me'], queryFn: fetchMe, enabled: false })
  const memberId = me.data?.id
  const queryKey = ['followingCategories', memberId]
  // 화면을 옮겨도 변경 요청이나 재확인을 기다리는 항목은 계속 잠근다.
  const changeKey = ['categoryChanges', memberId]
  const { data: changes } = useQuery<Changes>({
    queryKey: changeKey,
    initialData: {},
    enabled: false,
    queryFn: () => ({}),
  })

  const list = useQuery({
    queryKey,
    enabled: memberId !== undefined,
    retry: false,
    networkMode: 'always',
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    queryFn: async ({ signal }) => {
      const { items } = await withTimeout(fetchFollowingCategories, signal)
      if (!signal.aborted) {
        client.setQueryData<Changes>(changeKey, (current) =>
          Object.fromEntries(Object.entries(current ?? {}).filter(([, entry]) =>
            entry.state === 'saving' || (entry.state === 'rejected' &&
              items.some(({ id }) => id === entry.category.id) === entry.selected),
          )),
        )
      }
      return items
    },
  })

  async function toggle(category: Category, selected: boolean) {
    const id = category.id
    const current = client.getQueryData<Changes>(changeKey)?.[id]
    if (!memberId || (current && current.state !== 'rejected')) return

    function mark(state: Change['state']) {
      client.setQueryData<Changes>(changeKey, (previous) => ({
        ...previous,
        [id]: { category, state, selected: state === 'confirmed' ? !selected : selected },
      }))
    }

    mark('saving')
    let result: Change['state'] = 'confirmed'
    try {
      await withTimeout((signal) => changeCategoryFollow(id, selected ? 'DELETE' : 'PUT', signal))
    } catch (error) {
      if (error instanceof ApiError && error.status < 500 && ![408, 429].includes(error.status)) {
        mark('rejected')
        return
      }
      result = 'unknown'
    }
    await client.cancelQueries({ queryKey })
    mark(result)
    await client.invalidateQueries({ queryKey })
  }

  const selected = new Set(list.data?.map(({ id }) => id))
  const items: Category[] = [...(list.data ?? [])]
  for (const entry of Object.values(changes)) {
    if (entry.state === 'rejected') continue
    const { id } = entry.category
    if (!selected.has(id)) items.unshift(entry.category)
    if (entry.selected) selected.add(id)
    else selected.delete(id)
  }
  const waiting = me.isLoading || (memberId !== undefined && !list.data)
  return { memberId, waiting, list, changes, items, selected, toggle }
}
