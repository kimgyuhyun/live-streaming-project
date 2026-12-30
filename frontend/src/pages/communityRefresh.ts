import type { InfiniteData, QueryClient } from '@tanstack/react-query'
import type { PostItem, PostPage } from '../api/community.ts'

export async function refresh(client: QueryClient, deletedId?: number) {
  const queryKey = ['community']
  await client.cancelQueries({ queryKey })
  client.removeQueries({ queryKey, type: 'inactive' })
  if (deletedId !== undefined) {
    client.setQueriesData<PostItem | null>({
      queryKey: ['community', 'detail'],
      predicate: (query) => query.queryKey[3] === deletedId,
    }, null)
    client.setQueriesData<InfiniteData<PostPage>>({ queryKey: ['community', 'list'] }, (list) => list && ({
      ...list,
      pages: list.pages.map((page) => ({
        ...page,
        items: page.items.filter((item) => item.id !== deletedId),
      })),
    }))
  }
  await client.invalidateQueries({ queryKey })
}
