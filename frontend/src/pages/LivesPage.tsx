import { useEffect, useState } from 'react'
import { fetchBroadcasts } from '../api/broadcasts.ts'
import LiveCard from '../components/LiveCard.tsx'
import { mergeBroadcastPage, nextBroadcastRequest, type BroadcastListState } from './broadcastList.ts'
import styles from './LivesPage.module.css'

type Tab = 'live' | 'video'

// 전체 방송(메인 인기 LIVE의 전체보기, 사이드바 "전체 방송"). 탭: 라이브 / 동영상.
// 라이브는 메인 인기 LIVE와 같은 방송 목록(시청자 수 많은 순, 20개씩 "더 보기")이다.
// 동영상(다시보기)은 확장으로 만들 기능이라 빈 화면이다
function LivesPage() {
  const [tab, setTab] = useState<Tab>('live')
  const [lives, setLives] = useState<BroadcastListState | null>(null)
  const [loadingMore, setLoadingMore] = useState(false)

  useEffect(() => {
    let active = true
    fetchBroadcasts().then((response) => {
      if (active) setLives(mergeBroadcastPage(null, null, response))
    })
    return () => {
      active = false
    }
  }, [])

  async function loadMore(current: BroadcastListState) {
    const request = nextBroadcastRequest(current)
    setLoadingMore(true)
    try {
      const response = await fetchBroadcasts(request)
      setLives((state) => mergeBroadcastPage(state, request, response))
    } finally {
      setLoadingMore(false)
    }
  }

  return (
    <div className={styles.page}>
      <h1 className={styles.title}>전체 방송</h1>
      <div className={styles.tabs} role="tablist" aria-label="전체 방송">
        {(['live', 'video'] as const).map((value) => (
          <button
            key={value}
            className={`${styles.tab} ${tab === value ? styles.tabActive : ''}`}
            type="button"
            role="tab"
            aria-selected={tab === value}
            onClick={() => setTab(value)}
          >
            {value === 'live' ? '라이브' : '동영상'}
          </button>
        ))}
      </div>

      {tab === 'live' ? (
        <div className={styles.panel} role="tabpanel" aria-label="라이브">
          {lives &&
            (lives.items.length > 0 ? (
              <ul className={styles.grid}>
                {lives.items.map((live) => (
                  <li key={live.broadcastId}>
                    <LiveCard
                      live={{
                        title: live.title,
                        channelName: live.channelName,
                        viewers: live.viewerCount,
                        category: live.category,
                        tags: live.tags,
                      }}
                      to={`/channels/${live.channelId}`}
                      channelId={live.channelId}
                    />
                  </li>
                ))}
              </ul>
            ) : (
              <p className={styles.empty}>지금 방송 중인 채널이 없습니다</p>
            ))}
          {lives?.hasMore && (
            <div className={styles.loadMore}>
              <button
                className={styles.loadMoreButton}
                type="button"
                onClick={() => loadMore(lives)}
                disabled={loadingMore}
              >
                더 보기
              </button>
            </div>
          )}
        </div>
      ) : (
        <div className={styles.panel} role="tabpanel" aria-label="동영상">
          <p className={styles.empty}>아직 동영상이 없습니다.</p>
        </div>
      )}
    </div>
  )
}

export default LivesPage
