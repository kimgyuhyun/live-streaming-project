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

- [x] [경계] `useChatSettings` — should keep the new member settings when the previous member save completes after a member switch
- [x] [경계] `useChatSettings` — should prevent overlapping saves when navigating from settings to broadcast during a pending save
- [x] [경계] `ChatSettingsService.updateSlowMode` — should accept exactly three five ten thirty and sixty when checking each interval and its neighbors
- [x] [경계] `ChatSettingsService.updateAudience` — should keep both values when first audience and slow mode saves overlap
- [x] [경계] `ChatService.send` — should deliver just one message when one member sends five concurrently across two servers in ten second slow mode
- [x] [경계] `ChatService.send` — should avoid caching stale rules when settings change between database read and refill
- [x] [경계] `ChatService.send` — should avoid caching stale access when follow commits between database read and refill
- [x] [경계] `ChatService.send` — should avoid caching stale access when unfollow commits between database read and refill
- [x] [경계] `ChatService.send` — should send only the sender a seven second error without extending either limit when retrying after three and a half seconds
- [x] [경계] `ChatService.send` — should deny at 9999 milliseconds and deliver at 10000 when the interval is ten seconds
- [x] [경계] `ChatService.send` — should allow five rapid owner messages and rate limit the sixth when followers only and slow mode are enabled
- [x] [경계] `ChatService.send` — should reject the owner's sixth message at 5000 ms and allow it at 5001 ms when five messages were sent at time zero with followers only and slow mode enabled
- [x] [경계] `ChatService.send` — should reload from the database when an access or rules copy lacks a required field

### 예외

- [x] [예외] `useChatSettings` — should show the failure and retain the prior value when saving fails after navigating to broadcast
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
| 10 두 서버 5건 중 1건, 회원·채널 분리, 주인 예외와 도배 제한 | 테스트 | [경계] `ChatService.send` — should deliver just one message when one member sends five concurrently across two servers in ten second slow mode<br>[정상] `ChatService.send` — should isolate slow mode when another member sends or the same member changes channels<br>[경계] `ChatService.send` — should allow five rapid owner messages and rate limit the sixth when followers only and slow mode are enabled<br>[경계] `ChatService.send` — should reject the owner's sixth message at 5000 ms and allow it at 5001 ms when five messages were sent at time zero with followers only and slow mode enabled<br>5건은 동시 요청 예시값이다. 주인에게는 5초 안의 5번째와 6번째를 비교한다. |
| 11 60초에서 3초·꺼짐 전환 및 후원 독립 | 테스트 | [정상] `ChatService.send` — should allow the next send when sixty seconds becomes three or off after five seconds<br>[정상] `ChatService.publishDonation` — should deliver without resetting the last chat time when donating during slow mode<br>5초는 예시값이다. 3초로 줄인 경우 2,999ms 거절·3,000ms 허용도 확인한다. |
| 12 세 위치 즉시 저장·공유, 오류 복구, 불필요한 칸 숨김 | 테스트 | [정상] `ChatSettingsSections` — should save audience switch and interval immediately when edited in settings and reflect them in both broadcast controls<br>[정상] `QuickSettings` — should save audience switch and interval immediately when edited in quick settings and reflect them in menu and settings<br>[정상] `ChatMenu` — should save audience switch and interval inside the menu when edited and reflect them in quick settings and settings<br>[정상] `StudioBroadcastPage` — should show only supported settings with current values when opening the chat menu<br>[정상] `StudioBroadcastPage` — should show the saved interval in the menu when quick settings enable slow mode<br>[정상] `StudioDashboardPage` — should hide rules and banned words when showing the dashboard and all three settings controls<br>[예외] `useChatSettings` — should restore prior values and show the reason when saving fails in any of the three controls<br>[경계] `useChatSettings` — should keep the new member settings when the previous member save completes after a member switch<br>[경계] `useChatSettings` — should prevent overlapping saves when navigating from settings to broadcast during a pending save<br>[예외] `useChatSettings` — should show the failure and retain the prior value when saving fails after navigating to broadcast<br>각 위치의 참여 범위·간격·스위치와 실패 사유를 확인한다. 대시보드의 채팅 설정 링크는 남긴다. |

**커버리지:** AC 12개 / 시나리오 39개 / 미커버 0개 / 테스트 아닌 확인 0개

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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-23). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

백엔드 테스트의 행 번호는 별도 표기가 없으면 `ChatRestrictionIntegrationTest.java` 기준이다.

### AC 1 — 설정이 없는 채널에서 조회·독립 저장 후 재방송

✅ 충족
- 테스트 defaults, independentChanges, ownerOnly, concurrentFirstSave 403–455
- 구현 ChatSettingsService.java:12–49, ChatSettingsMapper.xml:10–26
- 근거 ALL·꺼짐·5초에서 꺼진 채 30초로 바꿔도 FOLLOWERS가 유지된다. 참여 범위를 바꾼 뒤 재방송해도 켜짐·30초가 남는다. 첫 동시 저장도 한 행이다. 참여 범위 저장 때 간격을 5로 덮는 변이는 418행에서 검출했다.

### AC 2 — 설정 API에 잘못된 값·누락 또는 비스트리머 요청

✅ 충족
- 테스트 allowedIntervals, badInputs, streamerRequired 434–488
- 구현 StudioChatSettingsController.java:27–67, SecurityConfig.java:66
- 근거 다섯 허용값과 각각의 이웃 정수, 누락·null·타입 오류에서 성공과 400 INVALID_INPUT을 구분한다. 일반 회원과 약관에 동의한 운영자 모두 세 경로에서 403이다.

### AC 3 — 팔로워 전용에서 비팔로워 쓰기 거절과 읽기·후원·주인 허용

✅ 충족
- 테스트 canReadAndDonate, ownerRate, followerError 534–545, 769–779, 805–814
- 구현 ChatService.java:49–74,235–243, ChatSendResult.java:18, ChatWebSocketHandler.java:103–106
- 근거 발신자만 FOLLOWERS_ONLY와 정확한 문구를 한 번 받는다. 다른 연결은 조용하고 비팔로워는 주인의 글과 후원 알림을 받는다.

### AC 4 — 거절 직후 팔로우·취소하면 다음 글에 반영

✅ 충족
- 테스트 immediatelyAfterChange 548–559
- 구현 FollowService.java:33–51, ChatControlCopies.java:27–35, ChatService.java:186–191
- 근거 거절→팔로우→다른 서버 전달→취소→거절을 확인한다. 구독자 메시지와 무수신도 검사한다.

### AC 5 — 두 서버에서 설정 변경과 사본 삭제 후 다음 글 판정

✅ 충족
- 테스트 bothServers, incompleteCopies, shorterOrOff 562–583, 782–802, 630–652
- 구현 ChatService.java:49–64,77–84,147–163, ChatSettingsService.java:43–49
- 근거 두 서버에서 참여 범위와 저속 모드 적용·해제, 두 키 삭제 뒤 재판정을 확인한다. 필드 누락은 DB로 보완한다. 현재 간격으로 재계산하는 동작은 60→3초에서 2,999/3,000ms로 별도 확인했다.

### AC 6 — DB 조회와 사본 재채움 사이 설정·팔로우·취소가 커밋된 경우

✅ 충족
- 테스트 changeBeforeRefill 및 doesNotCacheStale 세 건 685–728
- 구현 ChatControlCopies.java:27–52, ChatService.java:143–163
- 근거 두 번째 Lua 직전 다른 서버의 커밋을 기다린다. 직후 키 없음과 다음 판정·새 사본을 모두 확인한다. 읽기 번호 비교를 무조건 참으로 바꾸면 세 건 모두 699행에서 실패했다.

### AC 7 — 변경 표시 실패 시 503과 DB 불변

✅ 충족
- 테스트 markFailure, followMarkFailure 492–518
- 구현 ChatControlCopies.java:76–95, FollowService.java:33–56, ChatSettingsService.java:43–49
- 근거 트랜잭션 전에 표시 실패를 주입한다. 두 PUT과 팔로우·취소에서 503 CHAT_CONTROL_UNAVAILABLE, 설정 두 값과 관계·집계 0/1을 조회한다. 표시 키를 바꿔 실패 주입을 우회하면 498·509행에서 검출했다.

### AC 8 — 활동 제한 우선과 사본 적중 시 스크립트 1회·DB 조회 없음

✅ 충족
- 테스트 warmCopies, restrictedFirst 586–597, 817–825
- 구현 ChatService.java:64–74,147–163
- 근거 RESTRICTED 하나를 받고 추가 응답이 없다. 사본 생성 후 호출 이력을 비우고 실제 보내기 스크립트 1회와 SqlSessionTemplate 무호출을 확인한다.

### AC 9 — 10초 간격에서 3.5초 뒤 재시도와 정확한 만료

✅ 충족
- 테스트 roundedSeconds, exactInterval 731–766
- 구현 ChatService.java:66–92,174, ChatSendResult.java:27
- 근거 Redis 시각만 고정했다. 3.5초 뒤 발신자에게만 7초를 안내한다. 잔여 6,001/6,000ms의 7/6초, 반복 거절 후 마지막 성공 시각·도배 기록 불변, 9,999/10,000ms 거절·전달을 확인한다.

### AC 10 — 두 서버 동시 5건 중 한 건만 전달, 회원·채널 분리와 주인의 도배 제한

⚠️ 부분 충족
- 테스트 separateMemberAndChannel, deliversOnlyOneOfFiveConcurrentMessagesAcrossTwoServers, ownerRate 600–612, 670–683, 769–779
- 구현 ChatService.java:49–63,75–93,214–220
- 근거 시작 장벽으로 5건을 보내 실제 수신 1건과 거절 4건을 확인한다. 저속 시간 부등호 반전은 679행에서 검출했다. 다른 회원·채널은 허용되고 주인의 5번째는 성공, 6번째는 거절된다. 다만 ownerRate는 연속 호출뿐이다. 아래 rg 검색과 ChatWebSocketIntegrationTest.java:1015–1043 확인 결과 가장 오래된 기록이 5,100ms 또는 1,100ms 전인 경우만 비교한다. 구현이 5,000ms까지 포함하고 5,001ms부터 제외하는 경계를 검증하지 않는다.

### AC 11 — 60초를 3초 또는 꺼짐으로 바꾸거나 후원한 경우

✅ 충족
- 테스트 shorterOrOff, donationDoesNotRestart 630–667
- 구현 ChatService.java:77–84,235–243
- 근거 5초 뒤 단축·해제 시 다음 글을 허용한다. 3초 경계 양쪽도 확인한다. 후원은 201이고 구독자가 받으며 마지막 채팅 시각은 그대로다.

### AC 12 — 설정·빠른 설정·⋮에서 즉시 저장, 오류 복구와 제외 항목 숨김

✅ 충족
- 테스트 StudioBroadcastPage.test.tsx:179–264,501–514,525–534 (editControls, 저장 실패와 숨김 검사)
- 구현 useChatSettings.ts:10–29, ChatSettingsSections.tsx:10–39, StudioBroadcastPage.tsx:57,97–98,619–717, SlowModeControls.tsx:13–30, StudioDashboardPage.tsx:126–140
- 근거 세 위치에서 저장 인자와 공유된 표시값을 확인한다. 실패하면 저장 전 선택과 오류 사유가 보인다. 뺀 칸과 임시로 숨긴 금칙어가 없다. Vitest로 확인했고 실제 브라우저는 미확인이다.

### 요약

AC 12개 중 — ✅ 11 / ⚠️ 1 / ❌ 0

빌드 산출물에만 네 조건의 변이를 함께 적용했다. 의도한 단언에서 7건 모두 실패했다. 네 파일을 원상 복원한 뒤 설정 통합 테스트 27건, 프론트 43건이 통과했다. 전체 테스트는 실행하지 않았다.

### 추가 시나리오 제안

- [ ] [경계] `ChatService.send` — should reject the owner's sixth message at 5000 ms and allow it at 5001 ms when five messages were sent at time zero with followers only and slow mode enabled

### 가짜 테스트 목록

발견하지 못했다. (선택) AC 5의 `bothServers` 574–578행은 60초와 30초 모두 즉시 재전송을 막는다. `shorterOrOff`가 단축 적용을 검사한다. 두 서버에서도 남은 초를 확인하면 간격 변경을 직접 구분할 수 있다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 검증 절차 확인. AC 12개는 제공된 이슈 본문 사용
2. `Get-Content -Encoding UTF8 .claude/harness.json` → 테스트 실행 설정 확인
3. `git status -sb; Get-Date -Format yyyy-MM-dd; git diff --stat feat/chat/issue-169...HEAD; rg -n '^## |②' C:\tdd-harness\skills\test-scenarios\SKILL.md` → 분기·날짜·변경 파일과 경계 검사 위치 확인
4. `rg -n '^## |^\| [0-9]' docs/result/scenarios/issue-170.md` → AC 대조와 경계 예외 확인
5. `$i=0; Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/chat/ChatRestrictionIntegrationTest.java | ForEach-Object { $i++; "$i $_" } | Select-String 'void |should |private |class '` → 통합 테스트 설정·검증 지점 확인
6. `$i=0; Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/chat/ChatRestrictionIntegrationTest.java | ForEach-Object { $i++; "$i $_" } | Select-Object -Skip 313 -First 301` → API·독립 저장·오류·권한·사본·분리 단언 확인
7. `$i=0; Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/chat/ChatRestrictionIntegrationTest.java | ForEach-Object { $i++; "$i $_" } | Select-Object -Skip 614 -First 212` → 시간 경계·재채움 경쟁·동시 발행·오류 단언 확인
8. `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatService.java | ForEach-Object { $i++; "$i $_" }` → Lua 판정·시간·키·재채움 확인
9. `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatControlCopies.java | ForEach-Object { $i++; "$i $_" }` → 읽기 번호와 변경 중 표시 확인
10. `rg -n '변이' C:\tdd-harness\skills\tdd-loop\SKILL.md; rg -n '^## ' docs/result/prd/chat.md; Get-ChildItem backend/build -Name` → 변이 지침과 ADR 위치·빌드 산출물 확인
11. `$i=0; Get-Content -Encoding UTF8 docs/result/prd/chat.md | ForEach-Object { $i++; "$i $_" } | Select-Object -Skip 28 -First 154` → C4 사본·도배·저속 규칙 확인
12. `rg -n '^## ' C:\dev-standards\standards\CORE.md; rg -n '저속 모드|참여 범위|도배 제한' docs/result/spec-fixed.md; Get-ChildItem backend/build/classes/java/main/com/livestream/chat/*Copies*.class; Get-Content -Encoding UTF8 backend/build/green170.log -Tail 10` → 규칙 위치, 사양과 Green 산출물 확인
13. `$i=0; Get-Content -Encoding UTF8 backend/src/main/resources/mapper/chat/ChatSettingsMapper.xml | ForEach-Object { $i++; "$i $_" }` → 저장별 SQL 변경 열 확인
14. `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatSettingsService.java | ForEach-Object { $i++; "$i $_" }` → 설정 키·변경 흐름 확인
15. `Get-Content -Encoding UTF8 C:\dev-standards\standards\CORE.md` → 공통 규칙 확인
16. `rg -n '5000|5_000|5001|5_001|4999|4_999|five seconds|five second|5초' backend/src/test/java/com/livestream/chat; rg -n '^## ' docs/conventions.md; rg -n '^## ' docs/design.md` → 도배 시간 경계 기존 테스트와 규칙 절 위치 확인
17. `Get-Content -Encoding UTF8 docs/conventions.md` → 프로젝트 테스트·접근 경로 확인
18. `Get-Content -Encoding UTF8 docs/design.md` → 화면 요소 규칙 확인
19. `.\gradlew.bat test -x compileJava -x processResources -x compileTestJava --tests 'ChatRestrictionIntegrationTest$SettingsApi.independentChanges' --tests 'ChatRestrictionIntegrationTest$SettingsApi.*arkFailure' --tests 'ChatRestrictionIntegrationTest$SettingsSend.doesNotCacheStale*' --tests 'ChatRestrictionIntegrationTest$SettingsSend.deliversOnlyOne*' 2>&1 | Select-Object -Last 48` → 빌드 산출물에서 독립 저장·읽기 번호·표시 키·저속 조건 동시 변이 → 7 tests completed, 7 failed
20. `.\gradlew.bat test --tests 'ChatRestrictionIntegrationTest$Settings*' 2>&1 | Select-Object -Last 18` → 4개 산출물 복원 뒤 BUILD SUCCESSFUL
21. `rg -n 'rate|Rate|limit|Limit|second|millis' backend/src/test/java/com/livestream/chat/*Test.java -g '*Test.java'; Get-Content -Encoding UTF8 docs/result/spec-fixed.md | Select-Object -Skip 139 -First 5` → 도배 제한 사양 확인, 와일드카드 검색 재시도 필요
22. `rg -n -i 'rate.limit|rateLimit|window|500[01]|4_?999|5_?001|five seconds|five-second|5초' backend/src/test/java/com/livestream/chat -g '*Test.java'; rg -n 'FOLLOWERS_ONLY|SLOW_MODE|send\(|streamer' backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java; rg -n 'studio/\*\*' backend/src/main/java` → 기존 도배 창 검사, WebSocket 판정과 권한 확인
23. `$i=0; Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java | ForEach-Object { $i++; "$i $_" } | Select-Object -Skip 1014 -First 49` → 도배 시간 경계 입력 확인
24. `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/StudioChatSettingsController.java | ForEach-Object { $i++; "$i $_" }` → 입력 검증과 운영자 차단 확인
25. `$i=0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/follow/FollowService.java | ForEach-Object { $i++; "$i $_" } | Select-Object -First 100` → 팔로우와 취소 쓰기 경로 확인
26. `rg -n 'FOLLOWERS_ONLY|SLOW_MODE|후에 보낼' backend/src/main/java/com/livestream/chat/ChatSendResult.java; rg -n 'should .*settings|should .*menu|should .*restore|should .*hide|chatSettings' frontend/src/pages/StudioBroadcastPage.test.tsx; rg -n 'testsuite name' backend/build/test-results/test -g '*Settings*.xml'` → 문구와 화면 테스트 위치, 백엔드 통과 건수 확인
27. `$i=0; Get-Content -Encoding UTF8 frontend/src/pages/StudioBroadcastPage.test.tsx | ForEach-Object { $i++; "$i $_" } | Where-Object { $_ -match '^(1[0-9][0-9]|2[0-6][0-9]|5[0-3][0-9]) ' }` → 화면 공유·오류 복구·숨김 단언 확인
28. `$i=0; Get-Content -Encoding UTF8 frontend/src/pages/useChatSettings.ts | ForEach-Object { $i++; "$i $_" }` → 공통 상태 갱신과 오류 처리 확인
29. `rg -n 'Settings|audience|Audience|slowMode|SlowMode|채팅 설정|참여 범위|저속 모드|error|chat-settings' frontend/src/pages/ChatSettingsSections.tsx frontend/src/pages/StudioBroadcastPage.tsx frontend/src/pages/StudioDashboardPage.tsx frontend/src/pages/SlowModeControls.tsx frontend/src/api/chatSettings.ts` → 세 컨트롤과 API 연결 확인
30. `$i=0; Get-Content -Encoding UTF8 docs/result/scenarios/issue-170.md | ForEach-Object { $i++; "$i $_" } | Select-Object -Skip 159 -First 14` → 도배 경계 제외 근거 유무 확인
31. `Set-Location frontend; .\node_modules\.bin\vitest.cmd run src/pages/StudioBroadcastPage.test.tsx` → 세 위치의 화면 테스트 실행
32. `git status -sb; Get-Content -Encoding UTF8 docs/result/scenarios/issue-170.md -Tail 8` → 원상 복원 후 작업 트리와 기록 삽입 위치 확인

---

## AC 검증 (재검증 2026-12-23)

> `harness:ac-verifier` 출력 원문 (2026-12-23). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 10 — 채널 주인의 도배 제한 시간 경계

✅ 충족
- 테스트 `ChatRestrictionIntegrationTest.java:781–797`의 `ownerRateWindow`와 같은 파일 615–627행의 `fixedClock`을 확인했다.
- 구현 `ChatService.java:49–63,75–76,89`에서 주인도 도배 검사를 거친다. Redis는 현재 시각보다 5,000ms 넘게 오래된 기록만 제거한다.
- 근거 팔로워 전용과 저속 60초를 켜고 Redis 시각만 고정했다. 주인의 첫 다섯 건은 모두 SENT이고 5,000ms에는 RATE_LIMITED, 5,001ms에는 SENT다. 첫 검증에서 빠졌던 경계 양쪽을 확인했다.

### 요약

재검증 AC 1개 중 ✅ 1 / ⚠️ 0 / ❌ 0
최신 전체 AC 12개 중 ✅ 12 / ⚠️ 0 / ❌ 0

추가 시나리오와 가짜 테스트는 없다. 운영 코드가 그대로여서 변이 검사는 반복하지 않았다. 이번에는 테스트를 직접 재실행하지 않고 실행 결과 XML을 확인했다.

### 실행한 명령 목록

1. `git status -sb`, `git log -1 --oneline`, `git show --stat --oneline ecd380b`, `Get-Date -Format yyyy-MM-dd` → #170 브랜치와 테스트 파일 18행 추가, 검증일 확인
2. `rg -n '^## AC 검증|ownerRateWindow|5001 ms' docs/result/scenarios/issue-170.md` → 135·197행의 시나리오와 대조표, 앞 검증 원문 확인
3. `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/chat/ChatRestrictionIntegrationTest.java | Select-Object -Skip 780 -First 18` → 주인 전송 5건과 시간 경계 단언 확인
4. `rg -n 'testsuite name|5001 ms|ownerRateWindow' backend/build/test-results/test -g '*SettingsSend.xml'` → 새 테스트 포함 19건, 건너뜀·실패·오류 0건

나머지 AC는 첫 검증 판정을 유지한다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-23). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ V29 채널별 설정 테이블 — V29__create_chat_setting.sql
- ✅ 설정 GET과 참여 범위·저속 모드 PUT — StudioChatSettingsController.java, ChatSettingsService.java, ChatSettingsMapper.java, ChatSettingsMapper.xml, ChatSettings.java, Audience.java, chatSettings.ts
- ✅ chat:rules와 변경 중 집합, chat:access의 following, chat:slow와 Lua 판정 — ChatSettingsService.java, ChatService.java
- ✅ FOLLOWERS_ONLY·SLOW_MODE, 저속 모드 남은 초 — ChatSendResult.java, useChat.ts
- ✅ 팔로우·취소 사본 변경과 503 — FollowService.java
- ✅ 설정·메뉴·빠른 설정 연동 및 제외한 항목 숨김 — ChatSettingsSections.tsx, StudioBroadcastPage.tsx, StudioDashboardPage.tsx, SlowModeControls.tsx, useChatSettings.ts
- ✅ 관련 시나리오 및 승인된 생성자·약관 준비와 경계 테스트 — ChatRestrictionIntegrationTest.java, ChatWebSocketIntegrationTest.java, FollowServiceTest.java
- ✅ 승인된 메뉴와 빠른 설정 기대값 변경 및 화면 시나리오 — StudioBroadcastPage.test.tsx

목록에 있으나 바뀌지 않음:
- ChatWebSocketHandler.java 104~106행은 기존에 거부 결과의 코드와 문구를 보낸 연결에 전달한다.

### 🔴 1 — 회원 전환 전에 보낸 저장 응답이 새 회원의 설정을 덮는다

- 위치: `frontend/src/pages/useChatSettings.ts:12-20`
- 상황: A가 저속 모드를 60초로 켜고 저장 응답을 기다린다. 다른 탭에서 B로 로그인한 뒤 스튜디오 탭으로 돌아와 같은 화면에서 회원 정보와 B의 설정(꺼짐·5초)이 갱신된다. A의 응답이 뒤늦게 도착하면 B에게 켜짐·60초가 보인다. 이때 B가 간격만 바꿔도 스위치까지 켜진 채로 저장된다.
- 근거: 조회 키에는 회원 ID가 있지만 저장 요청에는 요청 시점의 회원 ID가 없다. 같은 훅에 새 회원 ID가 들어오면 React Query가 진행 중인 요청의 성공 콜백도 교체한다(`useMutation.ts:206-207`, `mutationObserver.ts:121-127`). 새 콜백은 B의 조회를 취소하고 A의 응답을 B의 키에 쓴다. `SlowModeControls.tsx:16-19`는 화면의 스위치 값도 함께 보낸다.
- 제안 시나리오: - [ ] [경계] `useChatSettings` — should keep the second member's settings when the first member's PUT promise resolves after rerendering the same hook with the second member ID and completing their GET

### 🔴 2 — 화면 이동 뒤 먼저 저장한 응답이 나중에 저장한 설정을 되돌려 표시한다

- 위치: `frontend/src/pages/useChatSettings.ts:14-26`
- 상황: 설정에서 팔로워 전용으로 저장해 DB에 반영됐지만 응답만 지연된다. 방송하기로 이동해 빠른 설정에서 저속 모드를 10초로 켜고 성공 응답을 받는다. 첫 PUT 응답이 마지막에 도착하면 빠른 설정과 메뉴가 꺼짐·5초로 돌아간다. 서버는 계속 10초를 적용한다.
- 근거: 두 경로가 조회 캐시만 공유한다. 화면을 이동하면 새 훅의 `save.isPending`은 false라서 다음 저장이 가능하다. 구독을 해제해도 첫 요청의 `options.onSuccess`가 실행된다(`mutationObserver.ts:139-141`, `mutation.ts:378`). `cancelQueries`는 이전 PUT 응답을 막지 않으며, 19행이 도착 순서대로 전체 설정을 덮어쓴다.
- 제안 시나리오: - [ ] [경계] `useChatSettings` — should retain the latest saved interval when the first committed audience PUT response is held until after switching routes with the same QueryClient and resolving the slow mode PUT

**요약** — 🔴 2 / 🟡 0 / ⚪ 0 · 범위 ❌ 0

**판단하지 않은 것**

- AC 재검증과 테스트 실행은 앞 단계의 범위다. 두 응답 순서는 코드와 설치된 라이브러리에서 확인했으며 실제 재현은 하지 않았다.
- 보안 감사와 실제 브라우저의 좁은 화면 배치는 별도 검증 대상이다.
- #169 사본 처리의 내부 설계는 변경 범위 밖이다. 이번 호출부와의 연동만 확인했다.

**실행한 명령 목록**

- `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` — 리뷰 기준과 기록 절차를 확인했다.
- `Get-Content -Raw -Encoding UTF8 .claude/harness.json` — 리뷰 대상과 생성 파일 제외 규칙을 확인했다.
- `Get-Date -Format yyyy-MM-dd; git status -sb; git diff feat/chat/issue-169...HEAD --stat` — 2026-12-23 feat/chat/issue-170에서 비교 대상 22개와 시나리오 문서의 미커밋 변경을 확인했다.
- `rg -n '^## ' docs/result/scenarios/issue-170.md` — 시그니처·위험·승인 절 위치를 찾았고 기존 코드 리뷰 절은 없었다.
- `rg -n '^## ' docs/result/prd/chat.md` — 기술 결정 절은 29행부터다.
- `rg -n '^## ' docs/conventions.md` — 경로와 장치, 계층 규칙 위치를 확인했다.
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-170.md | Select-Object -Index (9..101)` — 설정 저장과 사본·공유 키 계약을 확인했다.
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-170.md | Select-Object -Index (174..182)` — 승인된 메뉴 기대값 변경 두 건을 확인했다.
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-170.md | Select-Object -Index (202..217)` — 기존 위험에 회원 전환과 동시 저장이 포함된다.
- `rg -n '^### ' docs/result/prd/chat.md` — C2~C4 및 작은 결정의 위치를 확인했다.
- `Get-Content -Encoding UTF8 docs/result/prd/chat.md | Select-Object -Index (54..135)` — 발행 순서와 사본 읽기·변경 경계를 확인했다.
- `Get-Content -Encoding UTF8 docs/result/prd/chat.md | Select-Object -Index (156..181)` — 저속 간격과 세 화면의 저장 계약을 확인했다.
- `Get-Content -Encoding UTF8 docs/conventions.md | Select-Object -Index (4..94)` — 트래픽 경로와 백엔드·프론트 계층 규칙을 확인했다.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatService.java | ForEach-Object -Begin { $n=0 } -Process { "{0,4} {1}" -f (++$n),$_ }` — Lua의 검사 순서와 기록 시점, 세 번의 호출 한도를 대조했다.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatControlCopies.java | ForEach-Object -Begin { $n=0 } -Process { "{0,4} {1}" -f (++$n),$_ }` — 재사용한 읽기 번호와 DB 트랜잭션 전후 처리를 확인했다.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/Audience.java | ForEach-Object -Begin { $n=0 } -Process { "{0,4} {1}" -f (++$n),$_ }` — 참여 범위는 두 종류다.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatSettings.java | ForEach-Object -Begin { $n=0 } -Process { "{0,4} {1}" -f (++$n),$_ }` — 전체 응답에 세 필드가 있다.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatSettingsMapper.java | ForEach-Object -Begin { $n=0 } -Process { "{0,4} {1}" -f (++$n),$_ }` — 설정 조회와 잠금, 두 변경 메서드를 대조했다.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatSettingsService.java | ForEach-Object -Begin { $n=0 } -Process { "{0,4} {1}" -f (++$n),$_ }` — 채널 조회 후 사본 변경 안에서 잠그고 저장과 재조회를 수행한다.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/StudioChatSettingsController.java | ForEach-Object -Begin { $n=0 } -Process { "{0,4} {1}" -f (++$n),$_ }` — 로그인 회원, 역할, JSON 타입과 허용 간격 검사를 대조했다.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatSendResult.java | ForEach-Object -Begin { $n=0 } -Process { "{0,4} {1}" -f (++$n),$_ }` — 두 거부 코드와 남은 초 문구를 확인했다.
- `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/follow/FollowService.java | ForEach-Object -Begin { $n=0 } -Process { "{0,4} {1}" -f (++$n),$_ }` — 팔로우 행과 카운트 쓰기가 같은 변경 안에 있다.
- `Get-Content -Encoding UTF8 backend/src/main/resources/db/migration/V29__create_chat_setting.sql | ForEach-Object -Begin { $n=0 } -Process { "{0,4} {1}" -f (++$n),$_ }` — 키·기본값과 제약을 대조했다.
- `Get-Content -Encoding UTF8 backend/src/main/resources/mapper/chat/ChatSettingsMapper.xml | ForEach-Object -Begin { $n=0 } -Process { "{0,4} {1}" -f (++$n),$_ }` — 채널 행을 잠그고 MERGE가 다른 설정 열을 유지한다.
- `Get-Content -Encoding UTF8 frontend/src/api/chatSettings.ts | ForEach-Object -Begin { $n=0 } -Process { "{0,4} {1}" -f (++$n),$_ }` — 설정 API 세 경로의 요청과 반환 타입을 확인했다.
- `Get-Content -Encoding UTF8 frontend/src/pages/useChatSettings.ts | ForEach-Object -Begin { $n=0 } -Process { "{0,4} {1}" -f (++$n),$_ }` — 저장 성공 시 현재 옵션의 키에 전체 응답을 쓰고 저장 상태는 훅마다 가진다.
- `Get-Content -Encoding UTF8 frontend/src/pages/SlowModeControls.tsx | ForEach-Object -Begin { $n=0 } -Process { "{0,4} {1}" -f (++$n),$_ }` — 스위치와 간격을 항상 함께 전송한다.
- `Get-Content -Encoding UTF8 frontend/src/pages/ChatSettingsSections.tsx | ForEach-Object -Begin { $n=0 } -Process { "{0,4} {1}" -f (++$n),$_ }` — 회원 ID를 받아 훅의 조회값과 오류를 표시한다.
- `git diff feat/chat/issue-169...HEAD -- frontend/src/pages/StudioBroadcastPage.tsx` — 빠른 설정과 메뉴가 한 훅을 공유한다.
- `git diff feat/chat/issue-169...HEAD -- frontend/src/pages/StudioDashboardPage.tsx` — 대시보드에서 제외한 기능 표시를 제거했다.
- `git diff feat/chat/issue-169...HEAD -- frontend/src/components/useChat.ts` — 채팅 오류 타입이 두 개 늘었다.
- `git diff --diff-filter=M -U0 feat/chat/issue-169...HEAD -- backend/src/test/java/com/livestream/chat/ChatRestrictionIntegrationTest.java | Select-String '^(@@|-[^-])'` — 기존 줄 교체는 ChatService 생성자 준비다.
- `git diff --diff-filter=M -U0 feat/chat/issue-169...HEAD -- backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java | Select-String '^(@@|-[^-])'` — 기존 줄 교체는 ChatService 생성자 준비다.
- `git diff --diff-filter=M -U0 feat/chat/issue-169...HEAD -- backend/src/test/java/com/livestream/follow/FollowServiceTest.java | Select-String '^(@@|-[^-])'` — 기존 줄 교체는 FollowService 생성자 준비다.
- `git diff --diff-filter=M -U0 feat/chat/issue-169...HEAD -- frontend/src/pages/StudioBroadcastPage.test.tsx | Select-String '^(@@|-[^-])'` — 지운 기대값은 승인된 두 시나리오에 속한다.
- `rg -n 'ChatSendResult|sendError|send\(|result\.' backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java` — 기존 핸들러가 거부 코드와 문구를 발신 연결에 보낸다.
- `rg -n 'StudioBroadcastPage|StudioSettingsPage|QueryClient|staleTime|defaultOptions|queryClient.clear' frontend/src -g '!*.test.*' | Select-Object -First 80` — 두 경로가 한 QueryClient를 사용한다.
- `Get-Content -Encoding UTF8 frontend/src/layouts/StudioLayout.tsx | Select-Object -Index (0..95)` — StudioGate가 회원 정보를 Outlet으로 넘긴다.
- `rg -n "broadcast/live|broadcast/settings|NavLink|Link" frontend/src/components/StudioSidebar.tsx` — NavLink로 두 경로 사이를 이동한다.
- `rg -n "setOptions|currentMutation|reset\(|mutationKey|pending|onUnsubscribe" frontend/node_modules/@tanstack/query-core/src/mutationObserver.ts` — 대기 중인 요청 옵션 교체와 구독 해제 동작을 확인했다.
- `rg -n "options.onSuccess|await this.#retryer.start|removeObserver" frontend/node_modules/@tanstack/query-core/src/mutation.ts` — 요청이 끝나면 해당 요청의 options.onSuccess가 실행된다.
- `rg -n "setOptions|MutationObserver|useEffect" frontend/node_modules/@tanstack/react-query/src/useMutation.ts` — React가 다시 렌더링된 뒤 observer의 옵션을 갱신한다.
- `rg -n 'ChatSettingsSections|useOutletContext|useQuery' frontend/src/pages/StudioSettingsPage.tsx` — 설정 화면이 ChatSettingsSections를 렌더링한다.
- `rg -n "member|useChatSettings|overlap|save|실패|저장" docs/result/scenarios/issue-170.md | Where-Object { [int]($_.Split(":")[0]) -ge 103 -and [int]($_.Split(":")[0]) -le 160 }` — 계정 분리와 화면 간 저장 반영에 관한 시나리오를 대조했다.
- `rg -n "queryClient|mutation|window|session|document|fetch\(" frontend/src/api/client.ts` — 쿠키를 포함한 같은 출처 요청을 확인했다.
- `rg -n -A12 "^\.(menu |menuItem |select |quickItem )" frontend/src/pages/StudioBroadcastPage.module.css` — 메뉴와 선택 칸의 스타일 선언을 확인했다.

### 저장 경합 재현과 수정

- 회원 전환 후 도착한 이전 회원의 응답이 새 회원의 참여 범위를 ALL에서 FOLLOWERS로 덮은 횟수는 1회에서 0회로 줄었다.
- 저장 응답을 보류한 채 설정에서 방송하기로 이동했을 때 간격 선택이 가능한 경우는 1회에서 0회로 줄었다. 저장이 끝나면 다시 선택할 수 있고 팔로워 전용과 10초가 함께 표시된다.
- React Query의 회원별 mutationKey로 이전 회원의 응답 처리를 분리하고 useIsMutating으로 화면 간 저장 상태를 공유한다. 수정 전 두 테스트 모두 실패했고 수정 후 StudioBroadcastPage.test.tsx 45건이 통과했다.

---

## 코드 리뷰 (재리뷰 2026-12-23)

> `harness:code-reviewer` 출력 원문 (2026-12-23). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 회원 전환과 화면 이동 중 저장 처리 — useChatSettings.ts
- ✅ 승인된 경합 시나리오 두 건 추가 — StudioBroadcastPage.test.tsx
- ✅ 기존 저장 구조와 API, 운영 파일 및 테스트 대조 결과 유지 — 최초 코드 리뷰의 범위 대조 참조

목록에 있으나 바뀌지 않음:
- ChatWebSocketHandler.java는 기존 전달 경로를 그대로 사용한다.

### 기존 결함 재판정

- ✅ 최초 🔴 1 해결 — `useChatSettings.ts:16`의 회원별 mutationKey가 바뀌면 관찰자가 이전 요청에서 분리된다. 이전 요청은 원래 회원의 키를 유지한다.
- ✅ 최초 🔴 2 해결 — `useChatSettings.ts:14,28`에서 같은 회원의 진행 중인 요청을 화면 간 공유한다. 앞선 저장 응답이 오기 전에 새 화면에서 다음 설정을 저장하는 순서가 차단된다.

### 🔴 1 — 저장 중 화면을 옮기면 실패 이유가 사라진다

- 위치: `frontend/src/pages/useChatSettings.ts:14-16,25-29`, `frontend/src/pages/StudioBroadcastPage.tsx:681,717`
- 상황: 설정 화면에서 팔로워 전용을 선택하고 응답 전에 방송하기로 이동한다. 같은 계정의 빠른 설정은 이전 값인 모든 시청자로 표시되고 저장 중이라 잠겨 있다. 이때 PUT이 503 CHAT_CONTROL_UNAVAILABLE로 끝나면 잠금만 풀리고 실패 안내가 뜨지 않는다. 응답 전에 원래 설정 화면까지 돌아온 경우도 같다.
- 근거: 공유하는 값은 pending 건수뿐이다. 새 화면의 `save.error`는 새로 생성된 관찰자의 값이다. 이 관찰자는 이전 요청을 시작하지 않아 기본 상태로 남고, 정상 조회한 `query.error`도 비어 있다. 화면이 저장 중인 요청을 이어서 표시하지만 요청 실패 이유는 받을 수 없다. 이는 AC 12에서 명시한 저장 실패 안내가 누락되는 경로다.
- 제안 시나리오: - [ ] [예외] `useChatSettings` — should show the save failure and retain the prior value when a deferred audience PUT rejects with 503 after switching to broadcast with the same QueryClient and observing disabled controls

**요약** — 🔴 1 / 🟡 0 / ⚪ 0 · 범위 ❌ 0

**판단하지 않은 것**

- 기존 두 결함의 성공 응답 경로는 해결됐다. 추가로 발견한 실패 경로는 정적 검토 결과이며 테스트를 실행하지 않았다.
- 변경이 없는 백엔드와 보안·브라우저 검증은 재리뷰 대상에서 제외했다.

**실행한 명령 목록**

- `Get-Date -Format yyyy-MM-dd; git status -sb; git log -8 --oneline; git diff feat/chat/issue-169...HEAD --stat; git diff 5782859^...HEAD --stat` — 브랜치와 비교 범위를 확인했다. 재리뷰 대상은 시나리오, 테스트 및 훅 세 파일이다
- `rg -n "^## |^### .*재현|first member|committed audience|회원.*전환.*저장" docs/result/scenarios/issue-170.md` — 기존 원문과 재현 기록 위치를 확인했다
- `Get-Content -Encoding UTF8 docs/result/scenarios/issue-170.md | Select-Object -Index (557..561)` — 작업자가 기록한 두 실패와 수정 후 통과 결과를 대조했다
- `git diff --diff-filter=M -U0 5782859^...HEAD -- frontend/src/pages/StudioBroadcastPage.test.tsx | Select-String "^(@@|-[^-]|\+  it)"` — 승인된 두 테스트가 추가됐고 기존 단언은 지우지 않았다
- `Get-Content -Encoding UTF8 frontend/src/pages/useChatSettings.ts | ForEach-Object -Begin { $n=0 } -Process { "{0,4} {1}" -f (++$n),$_ }` — 회원별 저장 키와 저장 중 상태 공유, 오류 출처를 확인했다
- `rg -n "mutationCache|isMutating|subscribe|useSyncExternalStore" frontend/node_modules/@tanstack/react-query/src/useMutationState.ts` — 공유 저장 캐시의 구독 방식을 확인했다
- `rg -n "mutations|pending|useIsMutating" frontend/node_modules/@tanstack/react-query/src/useMutationState.ts | Select-Object -First 15` — useIsMutating은 pending만 센다
- `rg -n "getDefaultState|currentMutation|error:" frontend/node_modules/@tanstack/query-core/src/mutationObserver.ts | Select-Object -Last 10` — 새 관찰자는 자신이 시작한 요청이 없으면 기본 상태를 반환한다
- `rg -n 'settings.error|settings.saving' frontend/src/pages/StudioBroadcastPage.tsx` — 메뉴와 빠른 설정이 같은 훅의 오류만 표시한다

### 화면 이동 후 저장 실패 재현과 수정

- 팔로워 전용 저장 응답을 보류하고 방송하기로 이동한 뒤 503을 반환했다. 모든 시청자 값은 유지됐지만 빠른 설정의 실패 문구가 누락됐다. 회원별 최신 저장의 상태와 오류를 useMutationState로 함께 읽은 뒤 안내 누락이 1회에서 0회로 줄었다. 재시도에 성공하면 팔로워 전용으로 바뀌고 안내는 사라졌다.
- 수정 전 추가 테스트 1건 실패, 수정 후 StudioBroadcastPage.test.tsx 46건 통과, 실패 0건. 앱 타입 검사와 변경 파일 린트가 통과했다.

## 리팩터

생략 — 리뷰 🟡 0

## 보안 점검

스캔 생략 — security-scope: 해당 파일 없음

- origin/main 기준 security-scope 결과 scan false, hits 없음. yellow-decisions 검사에서 코드 리뷰와 보안 점검 모두 미결 0건이다.
- #169 머지를 반영한 뒤 관련 테스트 백엔드 77건과 프론트 60건이 통과했다.
- 전체 검증에서 백엔드 빌드와 테스트 1,374건, 프론트 린트·빌드와 테스트 581건이 통과했다. 실패 0건, perf lint 위반 0건이다. MyPointsPage.tsx 148·159행의 린트 경고와 Vite의 500kB 초과 청크 경고가 남았다.
- 실제 브라우저 화면은 미확인이다.

전체 검증: {verify} 통과, 코드 지문 3e713d8ae66761a829340ecc5ecc2a5711914684
