import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useCallback, useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react'
import { Link, useOutletContext } from 'react-router'
import { fetchBroadcastStats, type BroadcastStats } from '../api/broadcastStats.ts'
import { fetchCategories, updateCategory, type Category } from '../api/categories.ts'
import { fetchMyChannel, saveReplaySetting, updateTags, updateTitle, type ChannelResponse } from '../api/channels.ts'
import type { Audience } from '../api/chatSettings.ts'
import { errorMessage } from '../api/client.ts'
import { fetchDonationSummary } from '../api/donations.ts'
import { fetchMe, type MemberResponse } from '../api/members.ts'
import ChatAuthor from '../components/ChatAuthor.tsx'
import chatStyles from '../components/ChatPanel.module.css'
import ChatDonation from '../components/ChatDonation.tsx'
import ChannelImagePicker from '../components/ChannelImagePicker.tsx'
import HelpTip from '../components/HelpTip.tsx'
import {
  ChatIcon,
  ChevronRightIcon,
  CloseIcon,
  GaugeIcon,
  MoreVerticalIcon,
  SearchIcon,
} from '../components/icons.tsx'
import RestrictMemberModal from '../components/RestrictMemberModal.tsx'
import { useChat, type ChatDonationMessage, type ChatMessage } from '../components/useChat.ts'
import { useChatInput } from '../components/useChatInput.ts'
import { useFollowLatest } from '../components/useFollowLatest.ts'
import form from '../styles/form.module.css'
import { hlsUrl } from './broadcastView.ts'
import { isValidChannelTag } from './channelTags.ts'
import { HlsPlayer } from './LivePlayer.tsx'
import SlowModeControls from './SlowModeControls.tsx'
import styles from './StudioBroadcastPage.module.css'
import { AUDIENCES, useChatSettings, type SettingsControls } from './useChatSettings.ts'
// 버튼·스위치·라디오·안내 글은 설정 화면과 같은 모양을 쓴다
import parts from './StudioSettingsPage.module.css'

const OBS_GUIDE_PATH = '/studio/guide/obs'
const ALERTS_PATH = '/studio/broadcast/alerts'
const BROADCAST_REFETCH_INTERVAL = 5000
type MyChannelKey = readonly ['myChannel', number]

// 스튜디오 > 방송 관리 > 방송하기. 왼쪽: 미리보기·스트림 상태·방송 정보 / 가운데: 채팅 / 오른쪽: 빠른 설정.
// 미리보기, 송출 상태·통계, 방송 제목·카테고리·태그, 채팅을 제공한다.
function StudioBroadcastPage() {
  const { id: memberId } = useOutletContext<MemberResponse>()
  // 태그 목록 전체를 저장하므로 이전 회원의 채널을 새 회원의 입력에 쓰지 않는다.
  const channelKey: MyChannelKey = ['myChannel', memberId]
  // 송출을 켜고 끈 뒤 몇 초 안에 미리보기·상태가 바뀌도록 5초마다 다시 읽는다
  const channel = useQuery({ queryKey: channelKey, queryFn: fetchMyChannel, refetchInterval: BROADCAST_REFETCH_INTERVAL })
  const { data: broadcastStats } = useQuery({
    queryKey: ['studioBroadcastStats', channel.data?.id],
    queryFn: ({ signal }) => fetchBroadcastStats(signal),
    enabled: channel.isSuccess,
    refetchInterval: BROADCAST_REFETCH_INTERVAL,
  })
  const chatSettings = useChatSettings(memberId)

  if (channel.isPending) return null
  // 재조회만 실패하면 받아 둔 채널로 계속 보인다. 화면을 없애면 고른 파일과 쓰던 제목이 사라진다
  if (!channel.data) return <p role="alert">{errorMessage(channel.error)}</p>

  const { id, live, followerCount } = channel.data
  const stats = live ? broadcastStats : null

  return (
    <div className={styles.page}>
      <h1 className={parts.srOnly}>방송하기</h1>
      <div className={styles.layout}>
        <div className={styles.main}>
          <section className={styles.preview} aria-label="방송 미리보기">
            {live ? (
              <HlsPlayer src={hlsUrl(id)} />
            ) : (
              <div className={styles.offline}>
                <p className={styles.offlineTitle}>라이브 스트리밍을 시작하려면 스트리밍 소프트웨어를 연결하세요.</p>
                <p className={styles.offlineText}>방송 시작 및 종료는 스트리밍 소프트웨어에서 가능합니다.</p>
                <Link className={styles.guideButton} to={OBS_GUIDE_PATH}>
                  스트리밍 설정 안내
                </Link>
              </div>
            )}
          </section>
          <p className={styles.statusBar}>
            <span className={`${styles.dot} ${live ? styles.dotLive : ''}`} aria-hidden="true" />
            {live ? '라이브' : '오프라인'}
          </p>

          <div className={styles.below}>
            <div className={styles.stats}>
              <StreamStatus channelId={id} live={live} stats={stats} />
              <LiveStats channelId={id} followerCount={followerCount} stats={stats} />
            </div>
            <BroadcastInfo key={memberId} channel={channel.data} channelKey={channelKey} />
          </div>
        </div>

        <StudioChat key={id} channelId={id} memberId={memberId} settings={chatSettings} />
        <QuickSettings settings={chatSettings} />
      </div>
    </div>
  )
}

function Panel({ title, help, extra, children }: { title: string; help?: string; extra?: ReactNode; children: ReactNode }) {
  return (
    <section className={styles.panel} aria-label={title}>
      <div className={styles.panelHead}>
        <h2 className={styles.panelTitle}>
          {title}
          {help && <HelpTip label={title} text={help} />}
        </h2>
        {extra}
      </div>
      {children}
    </section>
  )
}

function Cell({ label, value, wide = false }: { label: string; value: ReactNode; wide?: boolean }) {
  return (
    <div className={`${styles.cell} ${wide ? styles.cellWide : ''}`}>
      <dt className={styles.cellLabel}>{label}</dt>
      <dd className={styles.cellValue}>{value}</dd>
    </div>
  )
}

function ElapsedTime({ startedAt }: { startedAt: string }) {
  const [now, setNow] = useState(Date.now)

  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 1000)
    return () => window.clearInterval(timer)
  }, [])

  const seconds = Math.max(0, Math.floor((now - Date.parse(startedAt)) / 1000))
  return [Math.floor(seconds / 3600), Math.floor(seconds / 60) % 60, seconds % 60]
    .map((part) => String(part).padStart(2, '0')).join(':')
}

function StreamStatus({ channelId, live, stats }: {
  channelId: number
  live: boolean
  stats?: BroadcastStats | null
}) {
  const resolution = stats?.width != null && stats.height != null ? `${stats.width}×${stats.height}` : '-'
  const bitrate = stats?.bitrateKbps != null ? `${stats.bitrateKbps.toLocaleString('ko-KR')} kbps` : '-'
  return (
    <Panel
      title="스트림 상태"
      help="스트리밍 소프트웨어에서 들어오는 방송 상태입니다"
      extra={
        <Link className={styles.headLink} to={`/channels/${channelId}`}>
          내 방송 보기
          <ChevronRightIcon className={styles.headLinkIcon} />
        </Link>
      }
    >
      <dl className={styles.cells}>
        <Cell label="상태" value={live ? '라이브' : '오프라인'} />
        <Cell label="방송 시간" value={stats ? <ElapsedTime key={stats.startedAt} startedAt={stats.startedAt} /> : '-'} />
        <Cell label="해상도" value={resolution} />
        <Cell label="비트레이트" value={bitrate} />
        <Cell label="FPS" value="-" wide />
      </dl>
    </Panel>
  )
}

// 방송 화면에 통계가 그대로 비치지 않게 "정보 보기"를 켰을 때만 값을 보인다.
function LiveStats({ channelId, followerCount, stats }: {
  channelId: number
  followerCount: number
  stats?: BroadcastStats | null
}) {
  const [shown, setShown] = useState(false)
  const { data: donationSummary } = useQuery({
    queryKey: ['broadcastDonationSummary', channelId],
    queryFn: ({ signal }) => fetchDonationSummary(signal),
    refetchInterval: BROADCAST_REFETCH_INTERVAL,
  })
  const donations = donationSummary
    ? `${donationSummary.count.toLocaleString('ko-KR')}건 · ${donationSummary.points.toLocaleString('ko-KR')}P`
    : '-'
  const value = (v: string) => (shown ? v : '•')
  const count = (v?: number | null) => value(v?.toLocaleString('ko-KR') ?? '-')

  return (
    <Panel
      title="실시간 통계"
      help="정보 보기를 켜면 숫자가 보입니다. 방송 화면에 통계가 비치지 않게 기본으로 숨깁니다"
      extra={
        <label className={styles.headSwitch}>
          정보 보기
          <input className={parts.switch} type="checkbox" role="switch" checked={shown} onChange={(e) => setShown(e.target.checked)} />
        </label>
      }
    >
      <dl className={`${styles.cells} ${shown ? '' : styles.cellsHidden}`}>
        <Cell label="동시 시청자" value={count(stats?.viewers)} />
        <Cell label="최고 동시 시청자" value={count(stats?.peakViewers)} />
        <Cell label="평균 동시 시청자" value={count(stats?.averageViewers)} />
        <Cell label="채팅 참여자" value={count(stats?.chatParticipants)} />
        <Cell label="팔로워수" value={value(followerCount.toLocaleString())} />
        <Cell label="후원수" value={value(donations)} />
      </dl>
    </Panel>
  )
}

function Row({ label, htmlFor, help, required = false, children }: {
  label: string
  htmlFor?: string
  help?: string
  required?: boolean
  children: ReactNode
}) {
  const name = (
    <>
      {label}
      {required && <span className={styles.required}>*</span>}
      {help && <HelpTip label={label} text={help} />}
    </>
  )
  return (
    <div className={styles.row}>
      {htmlFor ? (
        <label className={styles.label} htmlFor={htmlFor}>
          {name}
        </label>
      ) : (
        <span className={styles.label}>{name}</span>
      )}
      <div className={parts.control}>{children}</div>
    </div>
  )
}

function Radios<T extends string>({ name, options, value, onChange }: {
  name: string
  options: readonly { value: T; label: string }[]
  value: T
  onChange: (value: T) => void
}) {
  return (
    <div className={parts.choices} role="radiogroup" aria-label={name}>
      {options.map((option) => (
        <label key={option.value} className={parts.choice}>
          <input type="radio" name={name} checked={value === option.value} onChange={() => onChange(option.value)} />
          {option.label}
        </label>
      ))}
    </div>
  )
}

function BroadcastInfo({ channel, channelKey }: { channel: ChannelResponse; channelKey: MyChannelKey }) {
  const queryClient = useQueryClient()
  // 입력란은 처음 읽은 값으로 채운다. 저장하면 입력한 값이 곧 저장된 값이다
  const [title, setTitle] = useState(channel.title)
  const mutation = useMutation({
    mutationFn: () => updateTitle(title),
    onSuccess: (updated) =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: channelKey }),
        queryClient.invalidateQueries({ queryKey: ['channel', updated.id] }),
      ]),
  })
  const replay = useMutation({
    mutationKey: ['replaySetting', ...channelKey],
    mutationFn: (setting: NonNullable<ChannelResponse['replaySetting']>) => saveReplaySetting(setting),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: channelKey, exact: true }),
  })

  function handleSubmit(e: FormEvent) {
    e.preventDefault()
    mutation.mutate()
  }

  return (
    <div className={styles.info}>
      <form className={styles.row} onSubmit={handleSubmit}>
        <label className={styles.label} htmlFor="broadcast-title">
          방송 제목<span className={styles.required}>*</span>
        </label>
        <div className={parts.control}>
          <div className={parts.inline}>
            <input
              id="broadcast-title"
              className={`${form.input} ${parts.grow}`}
              value={title}
              onChange={(e) => setTitle(e.target.value)}
              maxLength={50}
              required
            />
            <button className={parts.primaryButton} type="submit" disabled={mutation.isPending}>
              저장
            </button>
          </div>
          {mutation.isError && (
            <p className={parts.error} role="alert">
              {errorMessage(mutation.error)}
            </p>
          )}
          {mutation.isSuccess && (
            <p className={parts.status} role="status">
              저장했습니다
            </p>
          )}
        </div>
      </form>

      <BroadcastCategory category={channel.category} channelKey={channelKey} />

      <BroadcastTags tags={channel.tags} channelKey={channelKey} />

      <Row label="미리보기 이미지" help="방송 목록에 보이는 대표 이미지입니다">
        <ChannelImagePicker
          kind="preview"
          channel={channel}
          notes={[
            '등록하지 않으면 방송 중인 화면으로 썸네일이 노출됩니다.',
            '권장 크기: 1280×720',
            '파일 형식: JPG, PNG, WebP (5MB 이하)',
          ]}
        />
      </Row>

      <Row label="다시보기 설정" help="방송이 끝난 뒤 다시보기 영상을 어떻게 올릴지 정합니다">
        <fieldset disabled={replay.isPending}>
          <Radios name="다시보기 설정" options={REPLAYS} value={channel.replaySetting ?? 'AUTO'}
            onChange={setting => replay.mutate(setting)} />
        </fieldset>
        <p className={parts.notes}>방송 중에 바꾼 설정은 다음 방송부터 적용됩니다.</p>
        {replay.isError && <p className={parts.error} role="alert">{errorMessage(replay.error)}</p>}
      </Row>
    </div>
  )
}

function validateTag(tag: string, tags: string[]): string | null {
  if (!isValidChannelTag(tag)) {
    return '태그는 공백·특수문자 없이 15자까지 입력할 수 있습니다'
  }
  if (tags.some((saved) => saved.toLowerCase() === tag.toLowerCase())) {
    return '같은 태그가 있습니다'
  }
  return null
}

function BroadcastTags({ tags = [], channelKey }: { tags: string[]; channelKey: MyChannelKey }) {
  const queryClient = useQueryClient()
  const [tag, setTag] = useState('')
  const [validationError, setValidationError] = useState<string | null>(null)
  const mutation = useMutation({
    mutationFn: (nextTags: string[]) => updateTags(nextTags),
    onSuccess: async (channel) => {
      const refreshReplay = queryClient.isMutating({ mutationKey: ['replaySetting', ...channelKey] })
      await queryClient.cancelQueries({ queryKey: channelKey, exact: true })
      queryClient.setQueryData<ChannelResponse>(channelKey, (current) =>
        current?.id === channel.id ? { ...current, tags: channel.tags } : current,
      )
      if (refreshReplay) void queryClient.invalidateQueries({ queryKey: channelKey, exact: true })
      void queryClient.invalidateQueries({ queryKey: ['channel', channel.id] })
    },
  })
  const inputDisabled = mutation.isPending || tags.length >= 5
  const error = validationError ?? (mutation.isError ? errorMessage(mutation.error) : null)

  function addTag() {
    if (inputDisabled || tag === '') return
    const validation = validateTag(tag, tags)
    setValidationError(validation)
    if (validation) return

    mutation.mutate([...tags, tag], { onSuccess: () => setTag('') })
  }

  return (
    <Row label="태그 (최대 5개)" htmlFor="broadcast-tag">
      <div className={parts.inline}>
        <div className={`${styles.searchField} ${parts.grow}`}>
          <SearchIcon className={styles.searchIcon} />
          <input
            id="broadcast-tag"
            className={styles.searchInput}
            placeholder="태그 입력 후 Enter 또는 추가 버튼을 클릭해주세요."
            value={tag}
            disabled={inputDisabled}
            aria-invalid={error ? true : undefined}
            aria-describedby={error ? 'broadcast-tag-error' : undefined}
            onChange={(e) => {
              setTag(e.target.value)
              setValidationError(null)
              mutation.reset()
            }}
            onKeyDown={(e) => {
              if (e.key !== 'Enter' || e.nativeEvent.isComposing || e.nativeEvent.keyCode === 229) return
              e.preventDefault()
              addTag()
            }}
          />
        </div>
        <button className={parts.secondaryButton} type="button" disabled={inputDisabled || tag === ''} onClick={addTag}>
          추가
        </button>
      </div>
      {error && <p id="broadcast-tag-error" className={form.error} role="alert">{error}</p>}
      {tags.length > 0 && (
        <ul className={styles.tagList} aria-label="방송 태그">
          {tags.map((saved) => (
            <li className={styles.tagChip} key={saved}>
              {saved}
              <button
                className={styles.iconButton}
                type="button"
                aria-label={`${saved} 태그 삭제`}
                disabled={mutation.isPending}
                onClick={() => {
                  setValidationError(null)
                  mutation.mutate(tags.filter((current) => current !== saved))
                }}
              >
                <CloseIcon className={styles.iconSvg} />
              </button>
            </li>
          ))}
        </ul>
      )}
      <ul className={parts.notes}>
        <li>공백 및 특수 문자 없이 15자까지 입력할 수 있습니다.</li>
        <li>등록한 순서대로 방송 정보에 노출됩니다.</li>
      </ul>
    </Row>
  )
}

function BroadcastCategory({ category, channelKey }: { category: Category | null; channelKey: MyChannelKey }) {
  const queryClient = useQueryClient()
  const categories = useQuery({ queryKey: ['categories'], queryFn: fetchCategories, staleTime: Infinity })
  const [search, setSearch] = useState('')
  const [open, setOpen] = useState(false)
  const mutation = useMutation({
    mutationFn: (categoryId: number | null) => updateCategory(categoryId),
    onSuccess: async (channel) => {
      const refreshReplay = queryClient.isMutating({ mutationKey: ['replaySetting', ...channelKey] })
      await queryClient.cancelQueries({ queryKey: channelKey, exact: true })
      queryClient.setQueryData<ChannelResponse>(channelKey, (current) =>
        current?.id === channel.id ? { ...current, category: channel.category } : current,
      )
      if (refreshReplay) void queryClient.invalidateQueries({ queryKey: channelKey, exact: true })
      setSearch('')
      setOpen(false)
      void queryClient.invalidateQueries({ queryKey: ['channel', channel.id] })
    },
  })
  const term = search.trim().toLowerCase()
  const choices = categories.data?.filter((item) => item.name.toLowerCase().includes(term)) ?? []

  return (
    <Row label="카테고리" htmlFor="broadcast-category">
      <div
        className={styles.categoryPicker}
        onBlur={(e) => {
          if (!e.currentTarget.contains(e.relatedTarget)) setOpen(false)
        }}
        onKeyDown={(e) => {
          if (e.key === 'Escape') setOpen(false)
        }}
      >
        <div className={styles.searchField}>
          <SearchIcon className={styles.searchIcon} />
          <input
            id="broadcast-category"
            className={styles.searchInput}
            placeholder="카테고리 검색"
            value={category?.name ?? search}
            readOnly={Boolean(category) || mutation.isPending}
            onFocus={() => setOpen(true)}
            onClick={() => setOpen(true)}
            onChange={(e) => {
              setSearch(e.target.value)
              setOpen(true)
            }}
          />
          {category && (
            <button
              className={styles.clearCategory}
              type="button"
              aria-label="카테고리 지우기"
              disabled={mutation.isPending}
              onClick={() => mutation.mutate(null)}
            >
              <CloseIcon className={styles.searchIcon} />
            </button>
          )}
        </div>
        {open && !category && categories.isSuccess && (
          choices.length > 0 ? (
            <ul className={styles.categoryChoices} aria-label="카테고리 후보">
              {choices.map((choice) => (
                <li key={choice.id}>
                  <button type="button" disabled={mutation.isPending} onClick={() => mutation.mutate(choice.id)}>
                    {choice.name}
                  </button>
                </li>
              ))}
            </ul>
          ) : (
            <p className={parts.notes} role="status">일치하는 카테고리가 없습니다.</p>
          )
        )}
      </div>
      {(categories.isError || mutation.isError) && (
        <p className={parts.error} role="alert">{errorMessage(mutation.error ?? categories.error)}</p>
      )}
    </Row>
  )
}

const REPLAYS = [
  { value: 'REVIEW', label: '확인 후 공개' },
  { value: 'AUTO', label: '자동 공개' },
  { value: 'NONE', label: '다시보기 없음' },
] as const

function StudioChat({ channelId, memberId: myId, settings }: {
  channelId: number
  memberId: number
  settings: SettingsControls
}) {
  const [restricting, setRestricting] = useState<{ memberId: number; nickname: string } | null>(null)
  const chat = useChat(channelId, true)
  const { listRef, handleScroll, follow } = useFollowLatest(chat.messages)
  const { message, changeMessage, error, handleSubmit } = useChatInput(chat, follow)
  // LOGIN_REQUIRED를 받은 뒤 로그인이 확인되면 연결을 새로 연다. 확인하는 길은 아래 둘이고, 먼저 확인된 쪽이 한 번만 연다
  const { dataUpdatedAt: memberReadAt } = useQuery({ queryKey: ['me'], queryFn: fetchMe, retry: false, enabled: false })
  const memberReadAtLogout = useRef<number | null>(null)
  const { loginRequired, reopen } = chat
  const reopenOnce = useCallback(() => {
    if (memberReadAtLogout.current === null) return
    memberReadAtLogout.current = null
    reopen()
  }, [reopen])
  // 1. 회원 조회가 새로 성공한다(다른 탭에서 로그인하고 돌아옴). PC 시계가 뒤로 갈 수 있어 크기가 아니라 다른지를 본다
  useEffect(() => {
    if (!loginRequired) {
      memberReadAtLogout.current = null
    } else if (memberReadAtLogout.current === null) {
      memberReadAtLogout.current = memberReadAt
    } else if (memberReadAt !== memberReadAtLogout.current) {
      reopenOnce()
    }
  }, [loginRequired, memberReadAt, reopenOnce])
  // 2. 받자마자 한 번 직접 확인한다. 이미 다시 로그인했는데 채팅만 옛 세션으로 연결돼 있을 수 있다.
  // 쿼리 캐시를 거치면 401일 때 화면 틀이 이 화면을 내린다. 채팅 때문에 쓰던 입력이 먼저 사라지지 않게 따로 부른다
  useEffect(() => {
    if (!loginRequired) return
    let waiting = true
    fetchMe().then(
      // 다른 회원으로 로그인했으면 열지 않는다. 화면은 아직 앞 회원의 것이다
      ({ id }) => { if (waiting && id === myId) reopenOnce() },
      () => {}, // 로그인이 풀렸거나 확인하지 못했다. 로그인 안내를 그대로 둔다
    )
    return () => { waiting = false }
  }, [loginRequired, myId, reopenOnce])

  // 이 화면은 언제나 내 채널이다. 내 글만 빼고 닉네임을 누르면 활동 제한 창을 연다
  function selectAuthor({ memberId, nickname }: ChatMessage | ChatDonationMessage) {
    if (memberId === undefined || nickname === undefined || memberId === myId) return undefined
    return () => setRestricting({ memberId, nickname })
  }

  return (
    <section className={`${styles.panel} ${styles.chat}`} aria-label="채팅">
      <div className={styles.panelHead}>
        <h2 className={styles.panelTitle}>채팅</h2>
        <ChatMenu settings={settings} />
      </div>
      {chat.reconnecting && <p className={chatStyles.reconnectNotice} role="status">다시 연결하는 중…</p>}
      <div className={chatStyles.messages} ref={listRef} onScroll={handleScroll} aria-live="polite">
        {chat.messages.length === 0 && <p className={chatStyles.empty}>아직 채팅이 없습니다</p>}
        {chat.messages.map((item) => item.type === 'CHAT' ? (
          <p className={chatStyles.message} key={item.id ?? item.localKey}>
            {item.nickname && (
              <ChatAuthor nickname={item.nickname} badge={item.badge} onSelect={selectAuthor(item)} />
            )}
            <span>{item.text}</span>
          </p>
        ) : item.type === 'DONATION' ? (
          <ChatDonation {...item} onSelect={selectAuthor(item)} key={item.id ?? item.localKey} />
        ) : (
          <p className={chatStyles.notice} role="status" key={item.localKey}>{item.message}</p>
        ))}
      </div>
      {chat.loginRequired ? (
        <p className={chatStyles.loginPrompt}>
          <Link className={chatStyles.loginLink} to="/login">로그인하고 채팅에 참여하세요</Link>
        </p>
      ) : (
        <form className={styles.chatForm} onSubmit={handleSubmit}>
          {error && <p className={chatStyles.inputError} role="alert">{error}</p>}
          <input
            className={form.input}
            value={message}
            onChange={(e) => changeMessage(e.target.value)}
            placeholder="채팅을 입력해주세요"
            aria-label="채팅 입력"
            required
          />
          <button className={parts.primaryButton} type="submit">채팅</button>
        </form>
      )}
      {restricting && <RestrictMemberModal {...restricting} onClose={() => setRestricting(null)} />}
    </section>
  )
}

// ⋮를 누르면 아래로 펼치는 채팅 설정 메뉴. 밖을 누르거나 Esc로 닫는다.
function ChatMenu({ settings }: { settings: SettingsControls }) {
  const [open, setOpen] = useState(false)
  const [view, setView] = useState<'main' | 'audience' | 'slow'>('main')
  const ref = useRef<HTMLDivElement>(null)

  useEffect(() => {
    if (!open) return
    function closeOnOutside(e: MouseEvent) {
      if (!ref.current?.contains(e.target as Node)) setOpen(false)
    }
    function closeOnEscape(e: KeyboardEvent) {
      if (e.key === 'Escape') setOpen(false)
    }
    document.addEventListener('mousedown', closeOnOutside)
    document.addEventListener('keydown', closeOnEscape)
    return () => {
      document.removeEventListener('mousedown', closeOnOutside)
      document.removeEventListener('keydown', closeOnEscape)
    }
  }, [open])

  const current = settings.settings
  const items = [
    { label: '참여 범위', value: AUDIENCES.find(item => item.value === current?.audience)?.label,
      Icon: ChatIcon, select: () => setView('audience') },
    { label: '저속 모드', value: current && `${current.slowModeEnabled ? '사용' : '사용 안 함'} · ${current.slowModeSeconds}초`,
      Icon: GaugeIcon, select: () => setView('slow') },
  ]

  return (
    <div className={styles.menuWrap} ref={ref}>
      <button
        className={styles.iconButton}
        type="button"
        aria-label="채팅 설정"
        aria-haspopup="menu"
        aria-expanded={open}
        onClick={() => {
          setView('main')
          setOpen(!open)
        }}
      >
        <MoreVerticalIcon className={styles.iconSvg} />
      </button>
      {open && (
        <ul className={styles.menu} role="menu" aria-label="채팅 설정">
          {view !== 'main' && (
            <li role="none">
              <button type="button" className={styles.menuItem} onClick={() => setView('main')}>뒤로</button>
            </li>
          )}
          {view === 'audience' && AUDIENCES.map(({ value, label }) => (
            <li key={value} role="none">
              <button
                className={styles.menuItem}
                type="button"
                role="menuitemradio"
                aria-checked={current?.audience === value}
                disabled={settings.saving}
                onClick={() => {
                  settings.setAudience(value)
                  setView('main')
                }}
              >
                {label}
              </button>
            </li>
          ))}
          {view === 'slow' && (
            <li className={styles.quickItem} role="none">
              <span>저속 모드</span>
              <SlowModeControls settings={settings} />
            </li>
          )}
          {view === 'main' && items.map(({ label, value, Icon, select }) => (
            <li key={label} role="none">
              <button className={styles.menuItem} type="button" role="menuitem" onClick={select} disabled={!current}>
                <Icon className={styles.menuIcon} />
                <span className={styles.menuLabel}>{label}</span>
                <span className={styles.menuValue}>{value}</span>
                <ChevronRightIcon className={styles.menuChevron} />
              </button>
            </li>
          ))}
          {settings.error && <li role="alert" className={form.error}>{settings.error}</li>}
        </ul>
      )}
    </div>
  )
}

function QuickSettings({ settings }: { settings: SettingsControls }) {
  const current = settings.settings
  return (
    <section className={styles.panel} aria-label="빠른 설정">
      <div className={styles.panelHead}>
        <h2 className={styles.panelTitle}>빠른 설정</h2>
      </div>
      <p className={styles.quickGroup}>방송 설정</p>
      <ul className={styles.quickList}>
        {current && (
          <>
            <li className={styles.quickItem}>
              <label htmlFor="quick-audience">참여 범위</label>
              <select
                id="quick-audience"
                className={styles.select}
                value={current.audience}
                disabled={settings.saving}
                onChange={e => settings.setAudience(e.target.value as Audience)}
              >
                {AUDIENCES.map(({ value, label }) => <option key={value} value={value}>{label}</option>)}
              </select>
            </li>
            <li className={styles.quickItem}>
              <span>저속 모드</span>
              <SlowModeControls settings={settings} />
            </li>
          </>
        )}
        {settings.error && <li role="alert" className={form.error}>{settings.error}</li>}
        <li>
          <Link className={`${styles.quickItem} ${styles.quickButton}`} to={ALERTS_PATH}>
            알림 설정
            <ChevronRightIcon className={styles.iconSvg} />
          </Link>
        </li>
      </ul>
    </section>
  )
}

export default StudioBroadcastPage
