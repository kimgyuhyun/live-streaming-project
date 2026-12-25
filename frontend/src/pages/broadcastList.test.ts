import { describe, expect, it } from 'vitest'
import type { BroadcastItem } from '../api/broadcasts.ts'
import { mergeBroadcastPage, nextBroadcastRequest, type BroadcastListState } from './broadcastList.ts'

function item(broadcastId: number): BroadcastItem {
  return {
    broadcastId,
    channelId: 100 + broadcastId,
    channelName: `채널${broadcastId}`,
    title: `제목${broadcastId}`,
    viewerCount: 1000 - broadcastId,
    startedAt: '2026-11-29T10:00:00',
    category: null,
    tags: [],
    profileImage: null,
    previewImage: null,
  }
}

function items(from: number, to: number): BroadcastItem[] {
  return Array.from({ length: to - from + 1 }, (_, i) => item(from + i))
}

const ids = (state: BroadcastListState) => state.items.map((it) => it.broadcastId)

describe('mergeBroadcastPage', () => {
  it('should append the next batch when it comes from the same snapshot', () => {
    const first = mergeBroadcastPage(null, null, { snapshot: 7, items: items(1, 20), hasMore: true })

    const merged = mergeBroadcastPage(first, { snapshot: 7, offset: 20 }, { snapshot: 7, items: items(21, 25), hasMore: false })

    expect(ids(merged)).toEqual(items(1, 25).map((it) => it.broadcastId))
  })

  it('should append when both the request and the response have snapshot null', () => {
    const first = mergeBroadcastPage(null, null, { snapshot: null, items: items(1, 20), hasMore: true })

    const merged = mergeBroadcastPage(first, { snapshot: null, offset: 20 }, { snapshot: null, items: items(21, 22), hasMore: false })

    expect(ids(merged)).toHaveLength(22)
  })

  it('should replace the list when the next batch comes with a different snapshot', () => {
    const first = mergeBroadcastPage(null, null, { snapshot: 7, items: items(1, 20), hasMore: true })

    const merged = mergeBroadcastPage(first, { snapshot: 7, offset: 20 }, { snapshot: 9, items: items(30, 31), hasMore: false })

    expect(merged).toEqual({ snapshot: 9, items: items(30, 31), hasMore: false, nextOffset: 20 })
  })
})

describe('nextBroadcastRequest', () => {
  it('should ask the same snapshot from offset 20 after the first batch', () => {
    const first = mergeBroadcastPage(null, null, { snapshot: 7, items: items(1, 20), hasMore: true })

    expect(nextBroadcastRequest(first)).toEqual({ snapshot: 7, offset: 20 })
  })

  it('should ask offset 40 after two batches even when an ended broadcast made a batch shorter than 20', () => {
    // 첫 묶음에서 끝난 방송 하나가 걸러져 19개만 왔다
    const first = mergeBroadcastPage(null, null, { snapshot: 7, items: items(1, 19), hasMore: true })
    const second = mergeBroadcastPage(first, nextBroadcastRequest(first), { snapshot: 7, items: items(21, 40), hasMore: true })

    expect(nextBroadcastRequest(second)).toEqual({ snapshot: 7, offset: 40 })
  })
})
