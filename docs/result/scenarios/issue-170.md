# 이슈 #170 — 팔로워 전용과 저속 모드로 채팅을 조절한다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/170
> PRD: `docs/result/prd/chat.md`
> 담당: kimgyuhyun
> 상태: 시나리오 승인

---

## 시그니처

### 관련 ADR

PRD chat C3·C4의 ADR(기술 결정)을 따른다. 두 서버가 같은 Redis의 Lua 스크립트(다른 명령이 끼어들지 않고 실행되는 코드)에서 로그인, 방송 중, 활동 제한, 참여 범위, 도배, 저속 모드를 순서대로 확인한다. 채널 주인에게는 로그인·방송 중·도배만 적용한다. 통과한 글만 기록하고 C2에 따라 발행한다. 후원은 참여 범위와 저속 모드를 읽거나 기록하지 않는다.

- #169 `ChatControlCopies.change(Copy, Supplier<T>)`로 DB 변경 전후 사본을 지우고 자기 변경 번호만 관리한다. 설정은 `new Copy("chat:rules:" + channelId, "chat:rules:changing:" + channelId)`, 팔로우·취소는 `Copy.access(channelId, memberId)`를 쓴다. 채널·본인·입력 확인 뒤, 중복 요청도 이 절차를 거친다.
- `READ_COPY_LUA`를 그대로 쓴다. 사본(원본 DB 값의 임시 복사본)은 10분, 읽기 번호는 10초다. 필수 항목이 빠지면 DB에서 다시 읽고 변경 중이 아니며 읽기 번호가 같을 때만 채운다. 닉네임까지 한 번에 확인하고 세 번째 호출까지 모르면 거절한다.
- 저속 모드를 적용한 성공 시각만 `chat:slow:{채널ID}:{회원ID}`에 60초 둔다. Redis TIME에 따라 마지막 성공 시각과 현재 간격으로 남은 초를 올림한다.

### 타입

`com.livestream.chat`에 아래 타입을 둔다. 로그인 회원의 채널을 쓰며 요청에서 채널을 받지 않는다.

```java
enum Audience { ALL, FOLLOWERS }
record ChatSettings(Audience audience, boolean slowModeEnabled, int slowModeSeconds) {}
record UpdateAudienceRequest(Audience audience) {}
record UpdateSlowModeRequest(Boolean slowModeEnabled, Integer slowModeSeconds) {}

// ChatSettingsService
ChatSettings get(long memberId)
ChatSettings updateAudience(long memberId, Audience audience)
ChatSettings updateSlowMode(long memberId, boolean enabled, int seconds)

// ChatService
ChatSendResult send(long channelId, long memberId, String sessionId, String text, boolean streamer)
// ChatSendResult(Code code, String message, Integer remainingSeconds)
static final ChatSendResult FOLLOWERS_ONLY
static ChatSendResult slowMode(int remainingSeconds)

// FollowService
void follow(long memberId, long channelId)
void unfollow(long memberId, long channelId)
```

| 경로 | 요청 | 성공 |
| --- | --- | --- |
| GET /api/studio/chat-settings | 본문 없음 | 200 ChatSettings |
| PUT /api/studio/chat-settings/audience | UpdateAudienceRequest | 200 ChatSettings |
| PUT /api/studio/chat-settings/slow-mode | UpdateSlowModeRequest | 200 ChatSettings |

요청 필드는 모두 필수다. 참여 범위는 ALL·FOLLOWERS, 간격은 꺼져 있어도 3·5·10·30·60초만 받는다. 설정 행이 없으면 ALL·false·5다. 첫 저장이 겹쳐도 채널 행을 잠그고 각자 맡은 열만 바꾼다.

### 에러 케이스

| 상황 | 코드 | 전달 |
| --- | --- | --- |
| 누락·잘못된 입력 | INVALID_INPUT | 400 |
| 스트리머가 아닌 회원 | FORBIDDEN | 403 |
| 설정·팔로우·취소 변경 표시 실패 | CHAT_CONTROL_UNAVAILABLE | 503 |
| 팔로워 전용에서 미팔로우 | FOLLOWERS_ONLY | 팔로워만 채팅할 수 있습니다 |
| 간격 미경과 | SLOW_MODE | {남은 초}초 후에 보낼 수 있습니다 |
| 확인 장애·재확인 한도 초과 | CHECK_FAILED | 잠시 후 다시 시도해 주세요 |

채팅 오류는 보낸 연결에만 ERROR로 한 번 보낸다. remainingSeconds는 저속 거절 시에만 값이 있다.

### 컴포넌트 Props

Props(화면 부품에 넘기는 값)는 `ChatSettingsSections()`, `StudioBroadcastPage()`, `StudioDashboardPage()`에서 받지 않는다. `ChatMenu`와 `QuickSettings`는 `{settings: ReturnType<typeof useChatSettings>}`를 받는다.

```ts
type Audience = 'ALL' | 'FOLLOWERS'
type SlowMode = { slowModeEnabled: boolean, slowModeSeconds: 3 | 5 | 10 | 30 | 60 }
type ChatSettings = SlowMode & { audience: Audience }
fetchChatSettings(): Promise<ChatSettings>
updateAudience(audience: Audience): Promise<ChatSettings>
updateSlowMode(mode: SlowMode): Promise<ChatSettings>
useChatSettings(memberId: number): {
  settings: ChatSettings | undefined
  saving: boolean
  error: string | null
  setAudience: (audience: Audience) => void
  setSlowMode: (mode: SlowMode) => void
}
```

React Query(서버에서 읽은 값을 화면 간 공유하는 도구) 키는 `['chatSettings', memberId]`다. 저장하면 전체 응답을 반영하고 실패하면 이전 값과 이유를 표시한다.

### 이 이슈에서 만들지 않는 것

금칙어는 #171로 미룬다. 본인인증·이모티콘 모드·첫 채팅 하이라이트·채팅 규칙·운영자 전용과 금칙어 칸은 숨긴다. 클린봇·주간 후원 랭킹과 채팅 참여자 집계는 그대로 둔다.

## 범위 확인

| 구분 | 이슈와 대조 |
| --- | --- |
| 저장 | V29 chat_setting(channel_id 기본 키, audience, slow_mode_enabled, slow_mode_seconds), chat:rules 및 changing, chat:slow 추가. chat:access에 following 추가 |
| API | 설정 3개, 채팅 오류 2개, 팔로우·취소의 503만 추가 |
| 기존 파일 | ChatService.java, ChatSendResult.java, ChatWebSocketHandler.java, FollowService.java, ChatSettingsSections.tsx, StudioBroadcastPage.tsx, StudioDashboardPage.tsx, useChat.ts와 관련 테스트 범위 안이다. ChatControlCopies는 수정하지 않는다 |

---

## 테스트 시나리오

### 정상

- [x] [정상] `ChatSettingsService.get` — should return ALL disabled and five seconds when the channel has no settings
- [x] [정상] `ChatSettingsService.updateAudience` — should preserve independent settings across broadcasts when both fields are saved and the interval changes while off
- [x] [정상] `StudioChatSettingsController` — should return full owner settings when GET and both PUTs use the signed in channel
- [x] [정상] `ChatService.send` — should allow reading and donations when a nonfollower cannot write in a followers only channel
- [x] [정상] `ChatService.send` — should deliver immediately after follow and reject immediately after unfollow when access was cached
- [x] [정상] `ChatService.send` — should apply audience and interval changes on both servers when copies are warm and after eviction
- [x] [정상] `ChatService.send` — should use one send script and no database reads when all copies are warm
- [x] [정상] `ChatService.send` — should isolate slow mode when another member sends or the same member changes channels
- [x] [정상] `ChatService.send` — should allow the next send when sixty seconds becomes three or off after five seconds
- [x] [정상] `ChatService.publishDonation` — should deliver without resetting the last chat time when donating during slow mode
- [x] [정상] `ChatSettingsSections` — should save audience switch and interval immediately when edited in settings and reflect them in both broadcast controls
- [x] [정상] `QuickSettings` — should save audience switch and interval immediately when edited in quick settings and reflect them in menu and settings
- [x] [정상] `ChatMenu` — should save audience switch and interval inside the menu when edited and reflect them in quick settings and settings
- [x] [정상] `StudioBroadcastPage` — should show only supported settings with current values when opening the chat menu
- [x] [정상] `StudioBroadcastPage` — should show the saved interval in the menu when quick settings enable slow mode
- [x] [정상] `StudioDashboardPage` — should hide rules and banned words when showing the dashboard and all three settings controls

### 경계

- [x] [경계] `ChatSettingsService.updateSlowMode` — should accept exactly three five ten thirty and sixty when checking each interval and its neighbors
- [x] [경계] `ChatSettingsService.updateAudience` — should keep both values when first audience and slow mode saves overlap
- [x] [경계] `ChatService.send` — should deliver just one message when one member sends five concurrently across two servers in ten second slow mode
- [x] [경계] `ChatService.send` — should avoid caching stale rules when settings change between database read and refill
- [x] [경계] `ChatService.send` — should avoid caching stale access when follow commits between database read and refill
- [x] [경계] `ChatService.send` — should avoid caching stale access when unfollow commits between database read and refill
- [x] [경계] `ChatService.send` — should send only the sender a seven second error without extending either limit when retrying after three and a half seconds
- [x] [경계] `ChatService.send` — should deny at 9999 milliseconds and deliver at 10000 when the interval is ten seconds
- [x] [경계] `ChatService.send` — should allow five rapid owner messages and rate limit the sixth when followers only and slow mode are enabled
- [x] [경계] `ChatService.send` — should reload from the database when an access or rules copy lacks a required field

### 예외

- [x] [예외] `StudioChatSettingsController` — should return INVALID_INPUT when audience or slow mode fields are missing null or invalid
- [x] [예외] `StudioChatSettingsController` — should forbid all three settings endpoints when the member is not a streamer
- [x] [예외] `ChatWebSocketHandler` — should send only the sender FOLLOWERS_ONLY and publish nothing when a nonfollower writes
- [x] [예외] `ChatWebSocketHandler` — should send only RESTRICTED when a restricted nonfollower writes in followers only mode
- [x] [예외] `ChatSettingsService` — should return 503 and preserve both fields when marking either settings change fails
- [x] [예외] `FollowService` — should return 503 and preserve membership and follower count when marking follow or unfollow fails
- [x] [예외] `ChatService.send` — should return CHECK_FAILED without publishing when rules cannot be loaded or remain unknown after three calls
- [x] [예외] `useChatSettings` — should restore prior values and show the reason when saving fails in any of the three controls
- [x] [예외] `useChatSettings` — should keep settings separate when another member signs in

핵심 경합 테스트는 Oracle과 Redis를 공유하는 두 서버 인스턴스에서 실행한다. 동시에 보낸 5건은 전송 결과와 구독자가 받은 수를 함께 센다. 옛 값 재기록은 실제 DB 조회가 끝나고 사본을 채우기 직전에 멈춰 변경을 커밋한 뒤 다시 진행한다. 사본 내용과 다음 메시지의 판정을 함께 확인한다.

| 메서드 이름 | 시나리오 |
| --- | --- |
| `deliversOnlyOneOfFiveConcurrentMessagesAcrossTwoServers` | [경계] `ChatService.send` — should deliver just one message when one member sends five concurrently across two servers in ten second slow mode |
| `doesNotCacheStaleRulesAfterSettingsChange` | [경계] `ChatService.send` — should avoid caching stale rules when settings change between database read and refill |
| `doesNotCacheStaleAccessAfterFollow` | [경계] `ChatService.send` — should avoid caching stale access when follow commits between database read and refill |
| `doesNotCacheStaleAccessAfterUnfollow` | [경계] `ChatService.send` — should avoid caching stale access when unfollow commits between database read and refill |

---

## 기존 구현으로 이미 동작하는 시나리오

설정을 켜는 준비 자체가 미구현이면 아래 동작도 Red에서 실패할 수 있다.

| 시나리오 | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [정상] `ChatService.send` — should allow reading and donations when a nonfollower cannot write in a followers only channel | `ChatWebSocketHandler.java:130-141`, `DonationService.java:51-85`에서 읽기와 후원은 참여 범위를 확인하지 않는다 | #169 기준 |
| [정상] `ChatService.publishDonation` — should deliver without resetting the last chat time when donating during slow mode | `ChatService.java:190-199`의 후원 발행은 보내기 제한과 별개다 | #169 기준 |
| [경계] `ChatService.send` — should allow five rapid owner messages and rate limit the sixth when followers only and slow mode are enabled | `ChatService.java:47-71`의 주인 예외와 공통 도배 제한 | #169 기준 |
| [예외] `ChatWebSocketHandler` — should send only RESTRICTED when a restricted nonfollower writes in followers only mode | `ChatService.java:56-59`, `ChatWebSocketHandler.java:104-106`에서 활동 제한 하나만 알린다 | #169 |
| [정상] `ChatService.send` — should isolate slow mode when another member sends or the same member changes channels | `ChatService.java:60-71`에서 일반 회원의 첫 메시지가 전달된다. 다른 회원·방도 공통 도배 한도 안에서 전달된다 | #169 기준 |

---

## 기대값이 바뀌는 기존 테스트

| 테스트 | 지금 기대값 | 새 기대값 | 이유 |
| --- | --- | --- | --- |
| `frontend/src/pages/StudioBroadcastPage.test.tsx:359-371` | 채팅 이용 권한·모든 사용자, 이모티콘 모드 포함 5줄 | [정상] `StudioBroadcastPage` — should show only supported settings with current values when opening the chat menu. 클린봇, 참여 범위·모든 시청자, 저속 모드·꺼짐·5초, 주간 후원 랭킹 4줄 | 사양 용어와 제외 항목 |
| `frontend/src/pages/StudioBroadcastPage.test.tsx:383-390` | 빠른 설정에서 이모티콘 모드 사용 시 메뉴에 사용 표시 | [정상] `StudioBroadcastPage` — should show the saved interval in the menu when quick settings enable slow mode. 빠른 설정에서 저속 모드를 켜면 저장된 간격을 메뉴에 표시하고 이모티콘 모드는 없다 | 제외한 옵션 대신 실제 저장값 연동 확인 |

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1 기본값, 재방송 유지, 독립 저장·꺼진 채 간격 변경 | 테스트 | [정상] `ChatSettingsService.get` — should return ALL disabled and five seconds when the channel has no settings<br>[정상] `ChatSettingsService.updateAudience` — should preserve independent settings across broadcasts when both fields are saved and the interval changes while off<br>[정상] `StudioChatSettingsController` — should return full owner settings when GET and both PUTs use the signed in channel<br>[경계] `ChatSettingsService.updateAudience` — should keep both values when first audience and slow mode saves overlap |
| 2 입력 오류와 권한 | 테스트 | [경계] `ChatSettingsService.updateSlowMode` — should accept exactly three five ten thirty and sixty when checking each interval and its neighbors<br>[예외] `StudioChatSettingsController` — should return INVALID_INPUT when audience or slow mode fields are missing null or invalid<br>[예외] `StudioChatSettingsController` — should forbid all three settings endpoints when the member is not a streamer<br>간격별 ±1, 누락·null·잘못된 참여 범위, 회원·운영자의 세 경로 거부. |
| 3 팔로워 전용 거부·문구·수신자, 읽기·후원·채널 주인 허용 | 테스트 | [예외] `ChatWebSocketHandler` — should send only the sender FOLLOWERS_ONLY and publish nothing when a nonfollower writes<br>[정상] `ChatService.send` — should allow reading and donations when a nonfollower cannot write in a followers only channel<br>[경계] `ChatService.send` — should allow five rapid owner messages and rate limit the sixth when followers only and slow mode are enabled |
| 4 팔로우·취소 직후 판정 | 테스트 | [정상] `ChatService.send` — should deliver immediately after follow and reject immediately after unfollow when access was cached |
| 5 방송 중 두 서버 다음 글과 사본 삭제 후 적용 | 테스트 | [정상] `ChatService.send` — should apply audience and interval changes on both servers when copies are warm and after eviction<br>[경계] `ChatService.send` — should reload from the database when an access or rules copy lacks a required field |
| 6 DB 조회 후 변경 완료 시 옛 사본 방지 | 테스트 | [경계] `ChatService.send` — should avoid caching stale rules when settings change between database read and refill<br>[경계] `ChatService.send` — should avoid caching stale access when follow commits between database read and refill<br>[경계] `ChatService.send` — should avoid caching stale access when unfollow commits between database read and refill |
| 7 변경 표시 불가 시 503, 설정·팔로우·팔로워 수 불변 | 테스트 | [예외] `ChatSettingsService` — should return 503 and preserve both fields when marking either settings change fails<br>[예외] `FollowService` — should return 503 and preserve membership and follower count when marking follow or unfollow fails<br>두 PUT과 팔로우·취소 모두 CHAT_CONTROL_UNAVAILABLE을 확인한다. |
| 8 활동 제한 우선, 사본이 있을 때 한 번 호출·DB 미조회 | 테스트 | [예외] `ChatWebSocketHandler` — should send only RESTRICTED when a restricted nonfollower writes in followers only mode<br>[정상] `ChatService.send` — should use one send script and no database reads when all copies are warm |
| 9 10초 간격의 올림 안내와 비전달, 반복 거절 시 두 제한 불변, 만료 | 테스트 | [경계] `ChatService.send` — should send only the sender a seven second error without extending either limit when retrying after three and a half seconds<br>[경계] `ChatService.send` — should deny at 9999 milliseconds and deliver at 10000 when the interval is ten seconds<br>3.5초는 예시값이다. 7초 안내와 함께 잔여 6,001ms·6,000ms의 7초·6초 경계, 거절 반복 뒤 마지막 성공 시각과 도배 기록을 확인한다. |
| 10 두 서버 5건 중 1건, 회원·채널 분리, 주인 예외와 도배 제한 | 테스트 | [경계] `ChatService.send` — should deliver just one message when one member sends five concurrently across two servers in ten second slow mode<br>[정상] `ChatService.send` — should isolate slow mode when another member sends or the same member changes channels<br>[경계] `ChatService.send` — should allow five rapid owner messages and rate limit the sixth when followers only and slow mode are enabled<br>5건은 동시 요청 예시값이다. 주인에게는 5초 안의 5번째와 6번째를 비교한다. |
| 11 60초에서 3초·꺼짐 전환 및 후원 독립 | 테스트 | [정상] `ChatService.send` — should allow the next send when sixty seconds becomes three or off after five seconds<br>[정상] `ChatService.publishDonation` — should deliver without resetting the last chat time when donating during slow mode<br>5초는 예시값이다. 3초로 줄인 경우 2,999ms 거절·3,000ms 허용도 확인한다. |
| 12 세 위치 즉시 저장·공유, 오류 복구, 불필요한 칸 숨김 | 테스트 | [정상] `ChatSettingsSections` — should save audience switch and interval immediately when edited in settings and reflect them in both broadcast controls<br>[정상] `QuickSettings` — should save audience switch and interval immediately when edited in quick settings and reflect them in menu and settings<br>[정상] `ChatMenu` — should save audience switch and interval inside the menu when edited and reflect them in quick settings and settings<br>[정상] `StudioBroadcastPage` — should show only supported settings with current values when opening the chat menu<br>[정상] `StudioBroadcastPage` — should show the saved interval in the menu when quick settings enable slow mode<br>[정상] `StudioDashboardPage` — should hide rules and banned words when showing the dashboard and all three settings controls<br>[예외] `useChatSettings` — should restore prior values and show the reason when saving fails in any of the three controls<br>각 위치의 참여 범위·간격·스위치와 실패 사유를 확인한다. 대시보드의 채팅 설정 링크는 남긴다. |

**커버리지:** AC 12개 / 시나리오 35개 / 미커버 0개 / 테스트 아닌 확인 0개

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 첫 저장 동시 요청에서 한쪽 설정 유실 | 시나리오 | [경계] `ChatSettingsService.updateAudience` — should keep both values when first audience and slow mode saves overlap |
| 이전 형식의 사본으로 미팔로우·활동 제한 오판 | 시나리오 | [경계] `ChatService.send` — should reload from the database when an access or rules copy lacks a required field |
| DB 장애나 반복 누락 때 허용하거나 무한 재시도 | 시나리오 | [예외] `ChatService.send` — should return CHECK_FAILED without publishing when rules cannot be loaded or remain unknown after three calls |
| 다른 회원의 설정 표시 | 시나리오 | [예외] `useChatSettings` — should keep settings separate when another member signs in |
| 채널 소유자를 입력받아 타인 설정 변경 | 시나리오 | [정상] `StudioChatSettingsController` — should return full owner settings when GET and both PUTs use the signed in channel |

AC 보강 제안은 첫 저장 경합, 불완전한 사본 재조회, 확인 실패 시 전송 거부, 계정별 조회·저장 분리다.

## 화면 확인 항목

자동 테스트와 별개로 실제 브라우저에서는 설정과 빠른 설정의 스위치 옆 간격 선택 칸, ⋮ 메뉴 안에서 값 선택과 실패 안내, 좁은 화면의 잘림·겹침, 대시보드에서 채팅 설정 링크만 남는지 확인한다. 실제 화면은 미확인이다.

## Red 기록

### 기존 구현으로 통과

없음

### 선언했지만 실패 (일반 Red로 처리)

아래 다섯 건 모두 설정 준비가 not implemented로 실패했다.

- `should allow reading and donations when a nonfollower cannot write in a followers only channel`
- `should isolate slow mode when another member sends or the same member changes channels`
- `should deliver without resetting the last chat time when donating during slow mode`
- `should allow five rapid owner messages and rate limit the sixth when followers only and slow mode are enabled`
- `should send only RESTRICTED when a restricted nonfollower writes in followers only mode`

### Red에서 고친 테스트

없음. 승인된 방송하기 메뉴·빠른 설정 기대값 두 곳은 실행 전에 변경했다.

### 백엔드

Gradle 종료 코드 1. ChatRestrictionIntegrationTest 73건 중 기존 46건 통과, 27건 실패. 두 서버 동시 요청은 SENT 5건(예상 1건), SLOW_MODE 0건(예상 4건)이었다. 설정 사본 읽기 번호는 없었다. 팔로우 요청은 503 대신 204, 확인 불가 때 CHECK_FAILED 대신 SENT였다. 나머지 23건은 미구현 예외다. 팔로우와 취소의 사본 경합은 아직 준비에서 멈춰 옛 값 재기록 수를 확인하지 못했다.

- `should return ALL disabled and five seconds when the channel has no settings`
- `should preserve independent settings across broadcasts when both fields are saved and the interval changes while off`
- `should return full owner settings when GET and both PUTs use the signed in channel`
- `should allow reading and donations when a nonfollower cannot write in a followers only channel`
- `should deliver immediately after follow and reject immediately after unfollow when access was cached`
- `should apply audience and interval changes on both servers when copies are warm and after eviction`
- `should use one send script and no database reads when all copies are warm`
- `should isolate slow mode when another member sends or the same member changes channels`
- `should allow the next send when sixty seconds becomes three or off after five seconds`
- `should deliver without resetting the last chat time when donating during slow mode`
- `should accept exactly three five ten thirty and sixty when checking each interval and its neighbors`
- `should keep both values when first audience and slow mode saves overlap`
- `should deliver just one message when one member sends five concurrently across two servers in ten second slow mode`
- `should avoid caching stale rules when settings change between database read and refill`
- `should avoid caching stale access when follow commits between database read and refill`
- `should avoid caching stale access when unfollow commits between database read and refill`
- `should send only the sender a seven second error without extending either limit when retrying after three and a half seconds`
- `should deny at 9999 milliseconds and deliver at 10000 when the interval is ten seconds`
- `should allow five rapid owner messages and rate limit the sixth when followers only and slow mode are enabled`
- `should reload from the database when an access or rules copy lacks a required field`
- `should return INVALID_INPUT when audience or slow mode fields are missing null or invalid`
- `should forbid all three settings endpoints when the member is not a streamer`
- `should send only the sender FOLLOWERS_ONLY and publish nothing when a nonfollower writes`
- `should send only RESTRICTED when a restricted nonfollower writes in followers only mode`
- `should return 503 and preserve both fields when marking either settings change fails`
- `should return 503 and preserve membership and follower count when marking follow or unfollow fails`
- `should return CHECK_FAILED without publishing when rules cannot be loaded or remain unknown after three calls`

### 프론트엔드

Vitest 종료 코드 1. StudioBroadcastPage.test.tsx 42건 중 기존 34건 통과, 8건 실패. 참여 범위 입력을 찾지 못한 7건과 저속 모드 저장 호출 누락 1건이다. 작업 폴더의 캐시 쓰기 권한 때문에 설정은 runner로 읽고 임시 폴더를 사용했다.

- `should save audience switch and interval immediately when edited in settings and reflect them in both broadcast controls`
- `should save audience switch and interval immediately when edited in quick settings and reflect them in menu and settings`
- `should save audience switch and interval inside the menu when edited and reflect them in quick settings and settings`
- `should show only supported settings with current values when opening the chat menu`
- `should show the saved interval in the menu when quick settings enable slow mode`
- `should hide rules and banned words when showing the dashboard and all three settings controls`
- `should restore prior values and show the reason when saving fails in any of the three controls`
- `should keep settings separate when another member signs in`

시나리오 대조 결과는 35개 중 누락·초과·개수 불일치 모두 0개다.

## Green 기록

- #170 35건(백엔드 27건·프론트 8건) 모두 통과했다. 관련 테스트까지 합쳐 백엔드 206건, 프론트 78건이 통과했다. 시나리오 수·이름 불일치 0건이다.
- 서비스 생성자 변경에 맞춰 테스트 세 파일의 주입 인자를 조정했다. 최초 실행에서 운영자 요청에 FORBIDDEN 대신 STUDIO_TERMS_NOT_AGREED가 먼저 왔다. 약관에 동의한 별도 운영자를 준비하고 403과 코드 단언은 유지했다. 해당 클래스 73건을 재실행한 뒤 관련 묶음을 다시 실행했다.
- V29로 chat_setting을 추가했다. #169 ChatControlCopies와 오류 코드·문구를 발신 연결에만 보내는 ChatWebSocketHandler는 그대로 쓴다.
- 동일 회원의 두 서버 동시 전송 5건은 저속 모드 적용 전 SENT 5건, 적용 후 SENT 1건·SLOW_MODE 4건이었다. 구독자는 1건만 받았고 도배 기록은 1건이었다.
- 설정 변경·팔로우·취소 각 1건에서 DB 조회와 재채움 사이 변경을 커밋했다. 재채움 뒤 옛 사본은 각 0건이었고 다음 전송은 각각 FOLLOWERS_ONLY·SENT·FOLLOWERS_ONLY였다. Red에서는 사본 준비가 끝나지 않아 이 세 경합의 방어 전 재기록 수는 미확인이다.
- 프론트 앱 타입 검사와 변경 파일 린트를 실행했다. 실제 화면은 미확인이다. 커버리지 측정 명령은 설정되어 있지 않다.
