# 이슈 #175 — 팔로우한 채널이 방송을 시작하면 알림함에 쌓인다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/175
> PRD: `docs/result/prd/viewer.md`
> 담당: 미지정
> 상태: 시나리오 승인

---

## 시그니처

### 관련 ADR

기술 결정 V7과 확정 사양 7절에 따른다. 방송별로 만든 기록과 회원별 알림을 함께 저장하거나 함께 되돌린다. 첫 묶음과 같은 시점에 읽지 않은 방송 번호 전체를 읽어야 늦게 만들어진 작은 번호가 읽음으로 바뀌지 않는다. 첫 응답과 읽음 요청의 크기는 이 번호 수에 비례한다.

### 타입

- `com.livestream.notification.NotificationScheduler.run(): void`는 전용 스레드 하나에서 3초마다 실행한다. `NotificationService.create(long broadcastId): int`는 방송 한 건의 생성 수를 반환한다. 수와 소요 시간을 기록한다. `NotificationPurger.run(): void`는 한 시간마다 지우기를 시도한다.
- `NotificationService.list(long memberId, Long before): NotificationPage` → `List<NotificationItem> items, boolean hasMore, List<Long> unreadBroadcastIds`. before 생략 시 첫 묶음과 전체 미읽음 번호, 더 보기에서는 번호 배열이 빈다. 목록은 방송 번호 내림차순 20개다.
- `NotificationItem(long broadcastId, long channelId, String channelName, String title, OffsetDateTime startedAt, OffsetDateTime readAt)`. 읽기 전 readAt은 null이다.
- `unread(long memberId): UnreadResponse` → `List<Long> broadcastIds` 최근 100개까지. `markRead(long memberId, List<Long> broadcastIds): ReadResponse` → `OffsetDateTime readAt`(변경이 없으면 null). 요청 `ReadRequest(@NotEmpty List<@NotNull @Positive Long> broadcastIds)`. 회원 번호는 로그인 정보에서만 구한다.
- `com.livestream.follow.FollowService`의 `status(long memberId, long channelId): FollowStatusResponse(boolean following, boolean notifying)`, `enableNotifications(long memberId, long channelId): void`, `disableNotifications(long memberId, long channelId): void`. 설정 성공은 204다.
- 화면은 같은 응답 필드에 번호는 number, 시각은 문자열, readAt은 문자열 또는 null을 쓴다. `fetchNotifications(before?: number): Promise<NotificationPage>`, `fetchUnreadNotifications(): Promise<UnreadResponse>`, `markNotificationsRead(broadcastIds: number[]): Promise<ReadResponse>`, `enableNotifications(channelId: number): Promise<void>`, `disableNotifications(channelId: number): Promise<void>`.

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 비로그인 | UNAUTHENTICATED | 401 |
| before가 1 미만, 방송 번호 배열 누락·비어 있음·null 원소·1 미만 원소 | INVALID_INPUT | 400 |
| 자기 채널 | CANNOT_FOLLOW_OWN_CHANNEL | 400 |
| 없는 채널 | CHANNEL_NOT_FOUND | 404 |
| 팔로우하지 않은 채널 설정 변경 | NOT_FOLLOWING | 409 |

### 컴포넌트 Props (화면이 받는 값)

두 헤더에서 로그인한 회원에게 `NotificationBell({memberId: number})`을 보인다. `FollowButton({channelId: number, channelName: string})`은 팔로우한 채널에서만 방송 시작 알림 버튼을 보인다.

### 이 이슈에서 만들지 않는 것

방송 시작 처리 변경, #176의 실시간 연결과 짧은 안내, 브라우저 푸시, 개별 읽기·삭제, 주기적인 숫자 조회.

## 범위 확인

- main 마지막 V30 다음 V31에 broadcast_notice, notification, follow.notify_since, broadcast(started_at), 읽지 않은 줄 색인과 notification(broadcast_id, member_id) 색인을 추가한다. Redis는 지우기 잠금 키 하나만 쓴다.
- GET /api/me/notifications, GET /api/me/notifications/unread, PUT /api/me/notifications/read, PUT·DELETE /api/channels/{id}/follow/notifications, GET /api/channels/{id}/follow의 notifying 추가. 승인된 V7의 첫 응답과 읽음 요청을 적용한다.
- 기존 파일은 FollowController, FollowService, FollowMapper와 XML, FollowStatusResponse, ErrorCode, Header와 CSS, StudioHeader, FollowButton, ChannelPage CSS, icons.tsx, api/follows.ts 및 관련 테스트다. 새 알림 코드와 테스트를 추가한다. V7 문서 수정은 별도 승인받았다.

---

## 테스트 시나리오

### 정상

- [x] [정상] `run` — should deliver once to only two enabled followers when one follower is muted and another member does not follow
- [x] [정상] `run` — should exclude late follows and reactivations when a broadcast has already started
- [x] [정상] `run` — should exclude withdrawn and muted followers when they opt out before delivery
- [x] [정상] `run` — should notify demo followers when a short broadcast has already ended
- [x] [정상] `run` — should notify when only another channel recently ended a broadcast
- [x] [정상] `list` — should keep the saved title and use the current channel name for missing titles when a channel is renamed
- [x] [정상] `NotificationBell` — should show channel names titles and start times and link to the channel when an ended broadcast is selected
- [x] [정상] `NotificationBell` — should clear the badge and highlight three new items only until closed when the inbox opens
- [x] [정상] `markRead` — should persist a common read time for three items when the member returns
- [x] [정상] `NotificationBell` — should highlight the next page too when all 21 new items are marked on opening
- [x] [정상] `NotificationBell` — should refresh only on mount and tab return when the header stays mounted
- [x] [정상] `FollowButton` — should toggle the pressed state icon and tooltip both ways when the member changes 방송 시작 알림
- [x] [정상] `status` — should persist mute and reactivation across requests and default to enabled when following again
- [x] [정상] `migration` — should enable existing follows from migration time when upgrading from V30
- [x] [정상] `markRead` — should leave another inbox and unread count untouched when one member lists and reads shared broadcast numbers
- [x] [정상] `disableNotifications` — should preserve delivered items and other members settings when muting and unfollowing

### 경계

- [x] [경계] `run` — should include equal times but exclude one second later when comparing activation with broadcast start
- [x] [경계] `run` — should suppress the restart when the previous broadcast ended 9 minutes 59 seconds earlier
- [x] [경계] `run` — should deliver the restart when the previous broadcast ended exactly 10 minutes earlier
- [x] [경계] `run` — should deliver once per member when two workers compete and run again
- [x] [경계] `create` — should reject duplicate records and orphan deliveries when writing directly to the database
- [x] [경계] `run` — should deliver a missing notice when the broadcast is 9 minutes 59 seconds old
- [x] [경계] `run` — should stop retrying when the broadcast is exactly 10 minutes old
- [x] [경계] `list` — should report no more items when there are exactly 20 deliveries
- [x] [경계] `list` — should return the newest 20 then the last item without overlap when there are 21 deliveries
- [x] [경계] `NotificationBell` — should show 받은 알림이 없습니다 without marking when the inbox is empty
- [x] [경계] `list` — should include every unread ID from the first query only when more than 100 are unread
- [x] [경계] `markRead` — should leave smaller and larger late IDs unread when they arrive between listing and marking
- [x] [경계] `NotificationBell` — should show the remaining count when a delayed delivery arrives before marking
- [x] [경계] `markRead` — should return null and preserve the original read time when the same IDs are submitted again
- [x] [경계] `markRead` — should mark all selected unread items when there are 1001 IDs
- [x] [경계] `NotificationBell` — should skip marking when the first page contains only previously read items and the unread set is empty
- [x] [경계] `unread` — should return the newest 100 IDs in descending order when 101 are unread
- [x] [경계] `Header` — should show 99 and open the inbox when 99 are unread
- [x] [경계] `Header` — should show 99+ when 100 are unread
- [x] [경계] `StudioHeader` — should show 99 and then 99+ and open the same inbox when the count reaches 100
- [x] [경계] `Header` — should hide both header bells when logged out
- [x] [경계] `enableNotifications` — should preserve activation time when already enabled and allow repeated mute
- [x] [경계] `status` — should return both flags false when the member does not follow
- [x] [경계] `run` — should purge all 1001 expired deliveries and their notice only once when two purgers compete with 29 day data present
- [x] [경계] `run` — should retain notices one second short of 30 days and remove exactly 30 day notices when purging 1000 deliveries
- [x] [경계] `markRead` — should accept ID one and before one when using the minimum valid number

### 예외

- [x] [예외] `run` — should roll back a failed broadcast and finish the other then deliver once to everyone when retrying
- [x] [예외] `run` — should keep broadcast start viewing and chat functional when notification creation fails
- [x] [예외] `markRead` — should reject absent empty null or nonpositive IDs when marking notifications
- [x] [예외] `list` — should reject before zero when requesting the next page
- [x] [예외] `NotificationController` — should reject all three inbox operations when unauthenticated
- [x] [예외] `FollowController` — should reject both notification settings when unauthenticated
- [x] [예외] `enableNotifications` — should reject both changes with NOT_FOLLOWING when the channel is not followed
- [x] [예외] `enableNotifications` — should reject both changes with CANNOT_FOLLOW_OWN_CHANNEL when the member owns the channel
- [x] [예외] `enableNotifications` — should reject both changes with CHANNEL_NOT_FOUND when the channel is missing
- [x] [예외] `NotificationBell` — should keep the count and offer 다시 시도 without marking when the first page fails
- [x] [예외] `NotificationBell` — should keep earlier items and retry the same page when loading more fails
- [x] [예외] `FollowButton` — should restore the old state and show 알림 설정을 바꾸지 못했습니다 when saving fails
- [x] [예외] `FollowButton` — should refresh follow status when saving returns 409
- [x] [예외] `NotificationBell` — should silently restore the badge from the server when marking fails
- [x] [예외] `NotificationBell` — should hide only the badge when unread lookup fails
- [x] [예외] `NotificationBell` — should discard previous inbox results when the signed in member changes

---

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [예외] `NotificationController` — should reject all three inbox operations when unauthenticated | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:45,67` | #1 |
| [예외] `FollowController` — should reject both notification settings when unauthenticated | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:45,67` | #1 |

## 기대값이 바뀌는 기존 테스트

| 테스트 | 지금 기대값 | 새 기대값 | 이유 |
| --- | --- | --- | --- |
| `frontend/src/pages/ChannelPage.test.tsx:467,476` | 팔로우 중에만 알림 설정 버튼 표시 | 팔로우 중에만 방송 시작 알림 버튼 표시 | 버튼의 접근 가능한 이름이 바뀐다. 표시와 숨김 단언은 모두 유지한다. |

## 준비 코드만 바뀌는 기존 테스트

| 테스트 | 바꿀 것 |
| --- | --- |
| `backend/src/test/java/com/livestream/follow/FollowControllerTest.java:74` | status가 following과 notifying을 반환하도록 준비한다. |
| `frontend/src/pages/ChannelPage.test.tsx:69,352,379,390,411,435,446,462` | 팔로우 응답에 notifying을 채우고 설정 API 대역을 둔다. |
| `frontend/src/components/ChatPanel.test.tsx:107,185,195,339`, `frontend/src/components/DonateButton.test.tsx:25`, `frontend/src/pages/LivePlayer.test.tsx:115` | 팔로우하지 않은 응답에 notifying false를 채운다. |
| `frontend/src/components/Header.test.tsx:11` | 로그인한 헤더에 미읽음 번호 응답을 준비한다. |

## AC 대조

번호는 위 체크박스 순서다. 2명·3개는 예시값이다.

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 받을 회원 | 테스트 | 1~4, 17. 켠 2명만 받고 미팔로우·끔·늦은 참여·취소는 제외한다. 시작과 동시와 1초 뒤, 종료한 데모도 확인한다. |
| 2. 같은 채널 재시작 | 테스트 | 18~19는 9분 59초와 정확히 10분, 5는 다른 채널이다. |
| 3. 한 번만 생성 | 테스트 | 20은 두 작업의 경쟁과 재실행, 21은 중복과 참조 대상 없는 알림 거절이다. |
| 4. 실패 격리 | 테스트 | 43은 일부 저장 뒤 실패 시 전부 취소·다른 방송 성공·다음 회차 복구, 44는 방송 시작·시청·채팅 유지, 22~23은 9분 59초와 10분이다. |
| 5. 목록과 이동 | 테스트 | 6~7은 현재 이름·저장된 제목·기본 제목·시작 시각·종료 후 이동, 24~26과 10은 20개와 21개·더 보기·빈 안내, 42와 46은 before 1과 0이다. |
| 6. 열 때 읽음 | 테스트 | 8~10은 3개·재진입·더 보기 강조, 24~25와 27~32는 전체 번호와 늦은 작은 번호·큰 번호 유지 및 숫자·재요청·빈 대상, 42·45는 1과 0 및 누락, 56은 실패 복구다. |
| 7. 두 헤더와 로그인 | 테스트 + 수동 확인 | 11, 33~37, 47~48, 57은 탭 복귀·99/100·두 헤더에서 열기·비로그인 숨김과 401·조회 실패다. 실제 좁은 폭의 잘림은 아래 좁은 화면 확인에 남긴다. |
| 8. 채널 설정 | 테스트 | 12~14는 버튼·설정 재조회·다시 팔로우·기존 데이터, 38~39는 중복과 미팔로우, 49~51은 켜기·끄기 양쪽의 409·400·404다. |
| 9. 회원 격리와 보존 | 테스트 | 15~16은 다른 회원의 목록·숫자·설정과 자신의 기존 알림 보존, 58은 회원 전환이다. |
| 10. 실패 안내 | 테스트 | 52~55는 첫 조회 오류 문구·다시 시도·숫자 유지, 더 보기 실패 시 목록 유지, 설정 복원·안내 및 409 재조회다. |
| 11. 지우기 | 테스트 | 40~41은 동시 실행 한 대, 1,000개와 1,001개, 29일·30일 직전과 정확히 30일을 확인한다. |

**커버리지:** AC 11개 / 시나리오 58개 / 미커버 0개 / 테스트 아닌 확인 1개

추가 확인은 V7의 입력 검증, 반복 요청, 더 늦은 작은 번호, 읽음·숫자 조회 실패, 409 재조회와 회원 전환이다. 이 조건도 AC 보강 대상으로 둔다.

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 계정 전환 뒤 이전 목록 노출 | 시나리오 | [예외] `NotificationBell` — should discard previous inbox results when the signed in member changes |
| 첫 조회 이후 재시도한 작은 번호까지 읽음 | 시나리오 | [경계] `markRead` — should leave smaller and larger late IDs unread when they arrive between listing and marking |
| 숫자 조회 상한으로 읽음 대상 누락 | 시나리오 | [경계] `list` — should include every unread ID from the first query only when more than 100 are unread |
| 켜기를 반복하면 시작 시각이 밀림 | 시나리오 | [경계] `enableNotifications` — should preserve activation time when already enabled and allow repeated mute |
| 읽음 저장 실패 뒤 숫자 소실 | 시나리오 | [예외] `NotificationBell` — should silently restore the badge from the server when marking fails |

## 좁은 화면 확인

화면의 실제 크기와 잘림은 jsdom에서 판단할 수 없다. 브라우저 폭 360px에서 로그인 후 일반·스튜디오 헤더의 종과 99+가 가려지지 않는지, 각각 열었을 때 같은 목록이 화면 안에 보이는지 확인한다. 첫 열기에서 읽음 처리되므로 헤더별로 읽지 않은 알림을 다시 준비한다. Green에서는 헤드리스 브라우저가 화면을 반환하지 않아 실제 폭은 미확인이다.

## 팔로워 1만 명 확인

테스트용 Oracle에 알림을 켠 팔로워 1만 명과 방송 하나를 준비해 NotificationScheduler.run을 한 번 실행했다. 작업 로그는 `broadcastId=1 count=10000 elapsedMs=595`였고 DB의 notification도 10,000행이었다. 로컬 한 번의 생성 시간이며 합격 기준이나 배포 환경의 화면 표시 시간이 아니다.

## 색인 확인

테스트 컨테이너의 별도 Oracle 사용자로 방송 10만 행, 알림 30만 행에 통계를 갱신했다. 색인을 하나씩 만들기 전후에 각각 한 번 예열한 뒤 JDBC로 조회를 마칠 때까지 5번 잰 중앙값이다. 실제 실행 계획은 DBMS_XPLAN.DISPLAY_CURSOR의 ALLSTATS LAST로 확인했다.

| 조회 | 전 → 후 계획 | 전 → 후 중앙값 | 결과 행 |
| --- | --- | --- | --- |
| 10분 안에 시작한 방송 | TABLE ACCESS FULL → IX_BROADCAST_STARTED RANGE SCAN | 2.757 → 1.604ms | 9 |
| 읽지 않은 번호 최대 100개 | TABLE ACCESS FULL → IX_NOTIFICATION_UNREAD RANGE SCAN DESCENDING | 10.994 → 2.881ms | 30 |
| 지울 방송의 회원 1,000명 | 기본 키 FAST FULL SCAN → IX_NOTIFICATION_BROADCAST RANGE SCAN | 11.650 → 4.499ms | 1,000 |

앞 방송을 찾는 부분은 NO_UNNEST로 같은 채널의 기존 IDX_BROADCAST_CHANNEL_STARTED를 쓰게 했다. 삭제 대상은 회원 번호 조회만 쟀다.

## Red 기록

### 기존 구현으로 통과

- `should reject all three inbox operations when unauthenticated` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:45,67`
- `should reject both notification settings when unauthenticated` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:45,67`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

- `should not show the notification bell before the member follows the channel`은 바뀐 이름의 버튼이 없어도 통과했다. 팔로우 직후 켜진 버튼까지 확인해 실패했다.
- `should exclude withdrawn and muted followers when they opt out before delivery`는 준비 시 미구현 매퍼를 불렀다. DB 시각을 직접 읽어 설정 요청 204 대신 404로 실패했다.
- `should enable existing follows from migration time when upgrading from V30`는 V31 미등록으로 실행 전에 Flyway 오류가 났다. 목표 버전 지정 전 적용할 목록에 31이 있는지 단언해 실패했다.

### 실행 결과

- Gradle 종료 1. 39개 중 인증 2개 통과, 나머지 37개는 알림 테이블·V31 부재, 응답 상태·필드 불일치로 실패했다. 수정한 마이그레이션만 다시 실행해 1개 단언 실패를 확인했다.
- Vitest 종료 1. 새 19개 모두 실패했다. NotificationBell 12개는 미구현 예외, 두 헤더와 FollowButton 7개는 숫자·버튼 불일치다. ChannelPage 재실행은 47개 중 버튼 이름 관련 2개 실패, 나머지 45개 통과다.
- check-scenarios 결과 시나리오 58개, 추가 테스트 58개, 불일치 0개다.

## Green 기록

관련 패키지와 화면에서 서버 114개와 화면 610개가 통과했다. 추가 시나리오 58개가 모두 포함됐다. 타입 검사 통과, 린트는 기존 MyPointsPage의 경고 2개가 남았다. 커버리지 명령은 설정되어 있지 않다.

### 준비 코드 수정

- `backend/src/test/java/com/livestream/follow/FollowControllerTest.java:74` — 조회 메서드와 두 상태값을 준비했다.
- `frontend/src/pages/ChannelPage.test.tsx:69,352,379,390,411,435,446,462`, `frontend/src/components/ChatPanel.test.tsx:107,185,195,339`, `frontend/src/components/DonateButton.test.tsx:25`, `frontend/src/pages/LivePlayer.test.tsx:115` — 팔로우 응답에 notifying을 추가했다.
- `frontend/src/components/Header.test.tsx:10` — 헤더 표시 때 읽는 미읽음 번호를 빈 배열로 준비했다.

### 장치에 기대는 테스트

- `should reject duplicate records and orphan deliveries when writing directly to the database` — `backend/src/main/resources/db/migration/V31__create_notification.sql:10,19,21` 방송과 알림 기본 키, 방송 기록을 가리키는 외래 키. 방송 기록 기본 키를 뺄 때는 참조 외래 키도 함께 뺀다.
- `should deliver once per member when two workers compete and run again` — `backend/src/main/resources/db/migration/V31__create_notification.sql:10,19,21` 두 기본 키와 참조 외래 키.
- `should roll back a failed broadcast and finish the other then deliver once to everyone when retrying` — `backend/src/main/java/com/livestream/notification/NotificationService.java:22` 생성 작업의 트랜잭션.
- `should purge all 1001 expired deliveries and their notice only once when two purgers compete with 29 day data present` — `backend/src/main/java/com/livestream/notification/NotificationPurger.java:24` Redis 잠금 획득 검사.
