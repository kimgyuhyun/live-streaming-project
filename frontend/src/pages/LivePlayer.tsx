import Hls from 'hls.js'
import { useCallback, useEffect, useRef, useState, type ReactElement, type ReactNode } from 'react'
import {
  ChatIcon,
  CoinIcon,
  FullscreenIcon,
  PauseIcon,
  PipIcon,
  PlayIcon,
  SettingsIcon,
  TheaterIcon,
  VolumeIcon,
  VolumeOffIcon,
} from '../components/icons.tsx'
import DonateButton from '../components/DonateButton.tsx'
import tip from '../styles/tooltip.module.css'
import { hlsUrl, type BroadcastView } from './broadcastView.ts'
import styles from './LivePlayer.module.css'
import { PlayerSettings } from './PlayerSettings.tsx'
import { watchUrl } from './watchUrl.ts'

// 글자를 넣는 칸. 여기서 누른 단축키(t·f)는 글자 입력이다
function isTextField(target: EventTarget | null): boolean {
  return target instanceof Element && target.closest('input, textarea, select, [contenteditable="true"]') !== null
}

// 스페이스는 버튼에 포커스가 있으면 그 버튼을 누르는 키라서 버튼도 뺀다
function ownsSpace(target: EventTarget | null): boolean {
  return isTextField(target) || (target instanceof Element && target.closest('button') !== null)
}

const INITIAL_RETRY_DELAY_MS = 1000
const MAX_RETRY_DELAY_MS = 30_000
const RETRY_JITTER_MS = 1000

type PlayerProps = {
  src: string
  // 넓은 화면(사이드바를 숨겨 영상을 키운다). 방송 화면이 RootLayout과 이어 준다
  theater?: boolean
  onToggleTheater?: () => void
  onPlaybackChange?: () => void
}

// hls.js로 재생한다(저지연 HLS. infra-validation 3절과 같은 lowLatencyMode).
// hls.js를 못 쓰는 브라우저(MSE가 없는 iOS Safari)는 HLS를 직접 재생하므로 video.src에 넣는다.
// 브라우저가 소리 있는 자동 재생을 막아 muted로 시작한다. 소리는 컨트롤의 소리 버튼으로 켠다.
// 영상이 끊기면 같은 주소로 다시 연다(PRD viewer "끊긴 영상 다시 열기"). 멈춰 있는 동안에는 열지 않고 재생을 누를 때 연다.
// 단축키: 스페이스 재생·정지, t 넓은 화면, f 전체 화면(키보드가 한글 상태여도 같은 자리의 키)
export function HlsPlayer({ src, theater = false, onToggleTheater, onPlaybackChange }: PlayerProps): ReactElement {
  const boxRef = useRef<HTMLDivElement>(null)
  const videoRef = useRef<HTMLVideoElement>(null)
  const hlsRef = useRef<Hls | null>(null)
  const notifyOnPlay = useRef<string | null>(null)
  const settingsRef = useRef<HTMLDivElement>(null)
  const [paused, setPaused] = useState(false)
  const [muted, setMuted] = useState(true)
  const [volume, setVolume] = useState(1)
  const [quality, setQuality] = useState<string | null>(null)
  const [settingsOpen, setSettingsOpen] = useState(false)
  // 라디오 모드: 화면을 가리고 소리만 듣는다. 영상 데이터는 그대로 받는다
  const [radio, setRadio] = useState(false)

  useEffect(() => {
    const video = videoRef.current
    if (!video) return
    const address = watchUrl(src)
    if (!Hls.isSupported()) {
      video.src = address
      return
    }
    const hls = new Hls({ lowLatencyMode: true })
    hls.loadSource(address)
    hls.attachMedia(video)
    hlsRef.current = hls

    let stoppedOnPause = false
    // 끊긴 뒤 아직 다시 열리지 않았다. startLoad는 이미 아는 목록만 다시 받으므로 주소부터 다시 열어야 한다
    let broken = false
    let retryDelay = INITIAL_RETRY_DELAY_MS
    let retryTimer: number | undefined
    let mediaRecoveredAt = -Infinity

    // 영상을 다시 붙이면 브라우저가 알림 없이 멈춘 상태로 되돌린다. 재생 중으로 돌려놓아야 정지 버튼이 그대로 동작한다
    const keepPlaying = () => {
      video.play()?.catch(() => {})
    }
    const reopen = () => {
      hls.loadSource(address)
      keepPlaying()
    }
    const stopLoading = () => {
      window.clearTimeout(retryTimer)
      hls.stopLoad()
      stoppedOnPause = true
    }
    const resumeLoading = () => {
      if (!stoppedOnPause) return
      stoppedOnPause = false
      if (broken) reopen()
      else hls.startLoad()
    }
    hls.on(Hls.Events.ERROR, (_event, error) => {
      if (!error.fatal) return
      // 자동 재생이 막히면 pause 없이 처음부터 멈춰 있다. 재생할 만큼 받고도 멈춰 있는 것으로 알아본다
      if (stoppedOnPause || (video.paused && video.readyState === HTMLMediaElement.HAVE_ENOUGH_DATA)) {
        stoppedOnPause = true
        broken = true
        return
      }
      // 되살린 직후 또 실패하면 기다렸다가 다시 연다. 되살리기만 쉬지 않고 되풀이하지 않는다
      if (error.type === Hls.ErrorTypes.MEDIA_ERROR && performance.now() - mediaRecoveredAt > MAX_RETRY_DELAY_MS) {
        mediaRecoveredAt = performance.now()
        hls.recoverMediaError()
        // hls.js가 치명적 오류에서 받기를 멈춰 두어, 되살리기만 하면 목록을 다시 받지 않는다
        hls.startLoad()
        keepPlaying()
        return
      }
      broken = true
      window.clearTimeout(retryTimer)
      // 송출이 끊기면 보던 사람 모두가 같은 순간에 오류를 받는다. 한꺼번에 다시 열지 않게 흩뜨린다
      retryTimer = window.setTimeout(reopen, retryDelay + Math.random() * RETRY_JITTER_MS)
      retryDelay = Math.min(retryDelay * 2, MAX_RETRY_DELAY_MS)
    })
    hls.on(Hls.Events.MANIFEST_PARSED, () => { broken = false })
    hls.on(Hls.Events.FRAG_BUFFERED, () => { retryDelay = INITIAL_RETRY_DELAY_MS })
    video.addEventListener('pause', stopLoading)
    video.addEventListener('play', resumeLoading)
    return () => {
      video.removeEventListener('pause', stopLoading)
      video.removeEventListener('play', resumeLoading)
      window.clearTimeout(retryTimer)
      hls.destroy()
      hlsRef.current = null
    }
  }, [src])

  // 영상의 실제 상태를 버튼 모양에 옮긴다(자동 재생 실패, 다른 경로로 멈춤 포함)
  useEffect(() => {
    const video = videoRef.current
    if (!video) return
    const sync = () => {
      setPaused(video.paused)
      setMuted(video.muted)
      setVolume(video.volume)
      setQuality(video.videoHeight > 0 ? `${video.videoHeight}p` : null)
    }
    const events = ['play', 'pause', 'volumechange', 'loadedmetadata', 'resize']
    events.forEach((name) => video.addEventListener(name, sync))
    return () => events.forEach((name) => video.removeEventListener(name, sync))
  }, [])

  // 설정 메뉴 밖을 누르면 닫는다
  useEffect(() => {
    if (!settingsOpen) return
    function closeOnOutside(e: MouseEvent) {
      if (!settingsRef.current?.contains(e.target as Node)) setSettingsOpen(false)
    }
    document.addEventListener('mousedown', closeOnOutside)
    return () => document.removeEventListener('mousedown', closeOnOutside)
  }, [settingsOpen])

  const togglePlay = useCallback(() => {
    const video = videoRef.current
    if (!video) return
    if (video.paused) {
      // 재생이 막히면(브라우저 정책) 멈춘 채로 둔다
      notifyOnPlay.current = src
      video.play()?.catch(() => {})
    } else {
      video.pause()
    }
  }, [src])

  function onVideoPause() {
    notifyOnPlay.current = src
    onPlaybackChange?.()
  }

  function onVideoPlay() {
    // 진입 직후 자동 재생은 채널 페이지가 이미 예약한 조회를 사용한다.
    const resumed = notifyOnPlay.current === src
    notifyOnPlay.current = null
    if (resumed) onPlaybackChange?.()
  }

  const toggleFullscreen = useCallback(() => {
    if (document.fullscreenElement) document.exitFullscreen().catch(() => {})
    else boxRef.current?.requestFullscreen().catch(() => {})
  }, [])

  // 단축키. Ctrl·Cmd·Alt와 같이 누른 것(브라우저의 Ctrl+F 찾기 등)은 건드리지 않는다
  useEffect(() => {
    function onKeyDown(e: KeyboardEvent) {
      if (e.ctrlKey || e.metaKey || e.altKey) return
      if (e.code === 'Space') {
        if (ownsSpace(e.target)) return
        // 페이지가 아래로 스크롤되지 않게 막는다
        e.preventDefault()
        togglePlay()
        return
      }
      if (isTextField(e.target)) return
      if (e.code === 'KeyT' && onToggleTheater) {
        e.preventDefault()
        onToggleTheater()
      } else if (e.code === 'KeyF') {
        e.preventDefault()
        toggleFullscreen()
      } else if (e.code === 'Escape') {
        setSettingsOpen(false)
      }
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [togglePlay, toggleFullscreen, onToggleTheater])

  function toggleMute() {
    const video = videoRef.current
    if (!video) return
    video.muted = !video.muted
    if (!video.muted && video.volume === 0) video.volume = 0.5
  }

  function changeVolume(value: number) {
    const video = videoRef.current
    if (!video) return
    video.volume = value
    video.muted = value === 0
  }

  // 멈췄다 다시 보면 늦어진 만큼 실시간 위치로 건너뛴다
  function goLive() {
    const video = videoRef.current
    const livePosition = hlsRef.current?.liveSyncPosition
    if (video && livePosition) video.currentTime = livePosition
    if (video?.paused) togglePlay()
  }

  function togglePip() {
    const video = videoRef.current
    if (!video) return
    if (document.pictureInPictureElement) document.exitPictureInPicture().catch(() => {})
    else video.requestPictureInPicture().catch(() => {})
  }

  const soundOff = muted || volume === 0
  const boxClass = [styles.box, paused && styles.paused, settingsOpen && styles.menuOpen].filter(Boolean).join(' ')

  return (
    <div ref={boxRef} className={boxClass}>
      <video
        ref={videoRef}
        className={styles.video}
        autoPlay muted playsInline
        onClick={togglePlay}
        onPause={onVideoPause}
        onPlay={onVideoPlay}
      />
      {radio && (
        <div className={styles.radio}>
          <VolumeIcon className={styles.radioIcon} />
          <p>라디오 모드</p>
        </div>
      )}
      <span className={styles.liveBadge}>LIVE</span>
      <div className={styles.controls}>
        <div className={styles.progress} />
        <div className={styles.bar}>
          <button className={styles.button} type="button" aria-label={paused ? '재생' : '정지'} onClick={togglePlay}>
            {paused ? <PlayIcon className={styles.icon} /> : <PauseIcon className={styles.icon} />}
          </button>
          <div className={styles.volume}>
            <button
              className={styles.button}
              type="button"
              aria-label={soundOff ? '소리 켜기' : '소리 끄기'}
              onClick={toggleMute}
            >
              {soundOff ? <VolumeOffIcon className={styles.icon} /> : <VolumeIcon className={styles.icon} />}
            </button>
            <input
              className={styles.volumeSlider}
              type="range"
              min={0}
              max={1}
              step={0.05}
              value={soundOff ? 0 : volume}
              onChange={(e) => changeVolume(Number(e.target.value))}
              aria-label="소리 크기"
            />
          </div>
          <button className={styles.liveButton} type="button" onClick={goLive}>
            <span className={styles.liveDot} />
            실시간
          </button>
          <span className={styles.spacer} />
          {document.pictureInPictureEnabled && (
            <button
              className={`${styles.button} ${tip.tooltip} ${tip.top}`}
              type="button"
              aria-label="PIP 모드"
              data-tooltip="PIP 모드"
              onClick={togglePip}
            >
              <PipIcon className={styles.icon} />
            </button>
          )}
          <div className={styles.settings} ref={settingsRef}>
            <button
              className={`${styles.button} ${tip.tooltip} ${tip.top}`}
              type="button"
              aria-label="설정"
              data-tooltip="설정"
              aria-haspopup="menu"
              aria-expanded={settingsOpen}
              onClick={() => setSettingsOpen((open) => !open)}
            >
              <SettingsIcon className={styles.icon} />
            </button>
            {settingsOpen && <PlayerSettings quality={quality} radio={radio} onRadioChange={setRadio} />}
          </div>
          {/* 넓은 화면을 이어 줄 틀이 없는 곳(스튜디오 미리보기)에서는 버튼을 두지 않는다 */}
          {onToggleTheater && (
            <button
              className={`${styles.button} ${tip.tooltip} ${tip.top}`}
              type="button"
              aria-label={theater ? '넓은 화면 끄기 (t)' : '넓은 화면 (t)'}
              data-tooltip={theater ? '넓은 화면 끄기 (t)' : '넓은 화면 (t)'}
              aria-pressed={theater}
              onClick={onToggleTheater}
            >
              <TheaterIcon className={styles.icon} />
            </button>
          )}
          <button
            className={`${styles.button} ${tip.tooltip} ${tip.top} ${tip.alignEnd}`}
            type="button"
            aria-label="전체 화면 (f)"
            data-tooltip="전체 화면 (f)"
            onClick={toggleFullscreen}
          >
            <FullscreenIcon className={styles.icon} />
          </button>
        </div>
      </div>
    </div>
  )
}

// 채팅을 접었을 때 영상 오른쪽에 뜨는 버튼. 후원은 채팅 칸의 후원 버튼과 같은 팝업을 연다(DonateButton)
export function ChatOpenButtons({
  channelId,
  live,
  onOpenChat,
}: {
  channelId: number
  live: boolean
  onOpenChat: () => void
}): ReactElement {
  return (
    <div className={styles.overlay}>
      <button
        className={`${styles.overlayButton} ${tip.tooltip} ${tip.left}`}
        type="button"
        aria-label="채팅 펼치기"
        data-tooltip="채팅 펼치기"
        onClick={onOpenChat}
      >
        <ChatIcon className={styles.icon} />
      </button>
      <DonateButton
        className={`${styles.overlayButton} ${tip.tooltip} ${tip.left}`}
        channelId={channelId}
        live={live}
        aria-label="후원하기"
        data-tooltip="후원하기"
      >
        <CoinIcon className={styles.icon} />
      </DonateButton>
    </div>
  )
}

// 플레이어 자리: 방송 중이면 플레이어, 아니면 그 자리에 상태 문구. overlay는 영상 위에 덮어 그린다
export function PlayerArea({
  view,
  channelId,
  overlay,
  theater,
  onToggleTheater,
  onPlaybackChange,
}: {
  view: BroadcastView
  channelId: number
  overlay?: ReactNode
  theater?: boolean
  onToggleTheater?: () => void
  onPlaybackChange?: () => void
}): ReactElement {
  return (
    <div className={`${styles.player} ${theater ? styles.theater : ''}`}>
      {view === 'live' ? (
        <HlsPlayer
          src={hlsUrl(channelId)}
          theater={theater}
          onToggleTheater={onToggleTheater}
          onPlaybackChange={onPlaybackChange}
        />
      ) : (
        <p className={styles.status}>{view === 'ended' ? '방송이 종료되었습니다' : '오프라인'}</p>
      )}
      {overlay}
    </div>
  )
}
