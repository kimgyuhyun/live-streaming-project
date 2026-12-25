import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, render, screen, waitFor } from '@testing-library/react'
import { RouterProvider } from 'react-router'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { FakeEventSource } from './components/fakeEventSource.ts'
import { router } from './router.tsx'

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
})

describe('overlay', () => {
  it('should open no stream and show no notice when an OBS overlay page is shown', async () => {
    const sockets: string[] = []
    vi.stubGlobal('EventSource', FakeEventSource)
    vi.stubGlobal('WebSocket', class {
      static readonly OPEN = 1
      constructor(url: string) { sockets.push(url) }
      addEventListener() {}
      close() {}
    })
    // 로그인한 브라우저여도 같다
    vi.stubGlobal('fetch', vi.fn(async () => Response.json({ id: 1, nickname: '나', role: 'MEMBER', profileImage: null })))
    FakeEventSource.reset()

    for (const page of ['chat', 'donations', 'tts']) {
      sockets.length = 0
      await act(() => router.navigate(`/overlay/7/${page}`))
      render(<QueryClientProvider client={new QueryClient()}><RouterProvider router={router} /></QueryClientProvider>)
      await waitFor(() => expect(sockets.length).toBeGreaterThan(0))
      expect(FakeEventSource.instances).toHaveLength(0)
      expect(screen.queryByRole('button', { name: '알림' })).toBeNull()
      expect(screen.queryByRole('status')).toBeNull()
      cleanup()
    }
  })
})
