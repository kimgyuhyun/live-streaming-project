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

### 리뷰 후 추가

- [ ] [경계] `run` — should skip an expired broadcast when a latch pauses the worker after candidate selection at nine minutes and fifty nine seconds until the database clock passes ten minutes
- [ ] [예외] `markRead` — should return INVALID_INPUT and leave broadcast seven unread when the request contains the fractional ID 7.9
- [ ] [경계] `NotificationBell` — should highlight item twenty one on the next page when a deferred mark returns null after another tab marks all twenty one IDs from the first snapshot
- [ ] [경계] `NotificationBell` — should keep the new unread badge when a deferred empty first page resolves after a tab return lookup reports one new ID
- [ ] [경계] `FollowButton` — should keep the bell muted when a deferred status refetch started with cached notifications enabled resolves with the old value after disabling succeeds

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

Chrome에서 폭 360px인 프레임에 실제 일반·스튜디오 헤더와 스타일을 각각 렌더링했다. 로그인한 스트리머와 미읽음 100개, 같은 방송 한 건의 목록을 모의 응답으로 준비했다. 두 헤더의 열기 전후 화면을 캡처해 종과 99+가 보이고, 종을 누르면 같은 채널 이름·새 알림 표시·제목·시작 시각이 잘리지 않고 보이는 것을 확인했다.

가로 좌표를 getBoundingClientRect로 측정했다. 일반 헤더의 종 버튼은 260~304px, 99+는 275.3~304px이고 스튜디오는 각각 248~292px, 263.3~292px이다. 두 알림함 모두 10~352px 안에 열렸다. 문서의 스크롤 폭은 360px, 알림 링크의 표시 폭과 스크롤 폭은 모두 324px이었다.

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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-24). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

서버 테스트 메서드의 줄은 `backend/src/test/java/com/livestream/notification/NotificationIntegrationTest.java` 기준이다. 화면 종 테스트는 `frontend/src/components/NotificationBell.test.tsx`다. V7의 첫 조회에서 받은 전체 미읽음 방송 번호만 읽음 처리하는 규칙을 적용했다. 실시간 알림은 #176 범위다.

### AC 1 — 채널 방송이 시작되면 알림을 켠 팔로워에게만 전달

✅ 충족
- 테스트 — `enabledOnly`, `late`, `optOut`, `demo`, `startBoundary`(190~242, 254~261).
- 구현 — `NotificationMapper.xml:30~35`, `FollowMapper.xml:7~13,20~32`.
- 근거 — 실제 수신자 집합이 켠 두 명과 일치한다. 시작과 동시에 켠 회원과 종료된 데모 방송을 포함하고 1초 늦은 활성화, 늦은 팔로우, 생성 전 취소·음소거를 제외한다.

### AC 2 — 같은 채널이 재시작하면 앞 방송 종료 후 10분부터 전달

✅ 충족
- 테스트 — `unrelated`, `restartAfter599`, `restartAfter600`(244~251, 264~281).
- 구현 — `NotificationMapper.xml:14~19`.
- 근거 — 같은 채널의 앞 방송이 599초 전에 끝나면 빈 집합, 600초 전에 끝나면 해당 회원 한 명이다. 다른 채널의 1초 전 종료는 영향을 주지 않는다.

### AC 3 — 두 작업이 경쟁하고 다시 돌아도 회원당 한 건

✅ 충족
- 테스트 — `race`, `constraints`(127~137, 284~309).
- 구현 — `V31__create_notification.sql:10,19,21`, `NotificationScheduler.java:35~48`.
- 근거 — 장벽으로 두 작업을 출발시키고 재실행한 뒤 방송 한 건과 회원 두 명의 중복 없는 수신을 확인한다. 직접 삽입 시 제약 이름도 확인한다. 세 제약을 모두 제거하면 방송 기록이 2건으로 늘었다.

### AC 4 — 생성 실패 시 해당 방송만 되돌리고 10분 전까지 재시도

✅ 충족
- 테스트 — `retryAfter599`, `retryAfter600`, `retryFailed`, `independent`(312~378).
- 구현 — `NotificationScheduler.java:27~49`, `NotificationService.java:22~26`, `NotificationMapper.xml:9~13`.
- 근거 — Oracle CHECK로 한 방송의 알림 삽입을 막으면 그 방송 기록과 수신자는 0건, 다른 방송은 한 건이다. 다음 회차에는 두 회원에게 각각 전달된다. 599초는 생성하고 600초는 제외한다. 방송 시작 후 실패해도 채널 조회는 live이고 채팅 전송은 SENT다. 트랜잭션 제거 시 실패한 방송 기록 한 건이 남았다.

### AC 5 — 알림함을 열면 최근 20개를 보고 더 불러오거나 채널로 이동

✅ 충족
- 테스트 — `savedTitle`, `fullPage`, `nextPage`, `minimum`, `zero`(384~397, 431~449, 506~512, 524~528), 종 테스트 54~64, 110~115행.
- 구현 — `NotificationMapper.xml:23~27,45~60`, `NotificationService.java:28~46`, `NotificationBell.tsx:74~84,125~138`.
- 근거 — 20개와 21개에서 더 보기 여부가 갈리고 다음 쪽에는 마지막 한 건만 있다. before 0은 거절하고 1은 허용한다. 현재 이름과 저장 제목·기본 제목, 시작 시각, 빈 안내를 확인한다. 종료 여부로 목록을 거르지 않고 링크는 채널 경로를 가리킨다.

### AC 6 — 열 때 받은 전체 미읽음만 처리하고 닫을 때까지 구분

✅ 충족
- 테스트 — `persistent`, `snapshot`, `lateIds`, `repeatRead`, `large`, `minimum`, `invalidIds`(400~408, 452~496, 506~521), 종 테스트 66~93, 110~133, 161~172행.
- 구현 — `NotificationMapper.xml:37~71`, `NotificationService.java:34~46,53~61`, `NotificationController.java:36~42`, `NotificationBell.tsx:50~56,80~96,128`.
- 근거 — 첫 조회 한 문장에서 100개를 넘는 미읽음 번호까지 가져온다. 1,001개도 같은 시각으로 처리한다. 중복 요청은 시각을 보존하고 늦게 추가된 작은 번호와 큰 번호 모두 남는다. 화면에서 3개 강조와 재진입 시 해제, 21번째 강조, 남은 숫자 재조회, 빈 대상 생략을 확인했다.

### AC 7 — 두 헤더의 숫자와 알림함, 좁은 화면과 비로그인

⚠️ 부분 충족
- 테스트 ✅ — 종 테스트 95~108, 174~182, 201~234행, `cap`, 두 `anonymous`(499~504, 531~538, 605~611). 99와 100, 두 헤더에서 열기, 탭 복귀와 비로그인 숨김, API 5개의 401을 확인했다.
- 구현 — `Header.tsx:147`, `StudioHeader.tsx:46`, `NotificationBell.tsx:28~48,120~124`, `NotificationMapper.xml:63~66`.
- 수동 확인 ⚠️ — `rg -n '360px|미확인|## AC 검증' docs/result/scenarios/issue-175.md`의 178행은 절차만 있고 결과는 “실제 폭은 미확인이다”였다. 실제 잘림 여부는 판정할 수 없다.

### AC 8 — 채널 종 상태를 저장하고 재팔로우와 기존 회원은 켠 상태로 시작

✅ 충족
- 테스트 — `rejoin`, `repeat`, `absent`, `notFollowing`, `own`, `missing`(556~568, 587~602, 614~629), `NotificationMigrationTest.java:28~54`, `FollowButton.test.tsx:34~48`, `ChannelPage.test.tsx:470~478`.
- 구현 — `FollowMapper.xml:7~28`, `FollowService.java:59~76`, `V31__create_notification.sql:1`, `FollowButton.tsx:25~50,77~88`.
- 근거 — 버튼 양방향 전환과 아이콘·안내, 별도 GET으로 저장값, 재팔로우 기본값과 V30 기존 행의 활성화 시각을 확인한다. 두 설정 요청 모두 미팔로우 409 NOT_FOLLOWING, 본인 400, 미존재 404다. 켜기를 반복해 시각을 덮어쓰는 변이를 검출했다.

### AC 9 — 회원별 알림과 설정을 분리하고 취소 후에도 기존 알림 보존

✅ 충족
- 테스트 — `isolation`, `retain`(411~428, 571~584), 종 테스트 184~197행.
- 구현 — `NotificationController.java:26~42`, `NotificationMapper.xml:37~40,50,70`, `FollowMapper.xml:25~32`, `NotificationBell.tsx:13~14,42~46,80~81`.
- 근거 — A가 공유 번호와 B 전용 번호를 함께 보내도 B의 두 건은 미읽음이고 설정도 유지된다. 끄기와 취소 후 A의 알림이 남고 계정 전환 뒤 늦은 응답은 무시한다. 읽음과 끄기에서 회원 조건을 각각 뺀 오류를 검출했다.

### AC 10 — 목록과 설정 요청 실패 시 기존 상태와 재시도 안내 유지

✅ 충족
- 테스트 — 종 테스트 135~159행, `FollowButton.test.tsx:50~67`.
- 구현 — `NotificationBell.tsx:74~100,133~138`, `FollowButton.tsx:43~50,81~92`.
- 근거 — 첫 조회 실패 시 숫자·문구와 읽음 미호출, 재시도 성공을 확인한다. 더 보기 실패 후 기존 항목과 같은 커서를 유지한다. 설정 실패 시 기존 버튼 상태와 정확한 문구를 확인하고 409면 상태를 다시 읽는다.

### AC 11 — 두 작업 중 한 대만 30일 지난 알림과 방송 기록 삭제

✅ 충족
- 테스트 — `compete`, `expiry`(635~683).
- 구현 — `NotificationPurger.java:21~33`, `NotificationMapper.xml:74~84`.
- 근거 — 1,001건은 두 묶음으로 지우고 29일 자료를 보존한다. 정확히 30일 된 1,000건은 지우고 1초 덜 지난 자료는 남는다. Redis 획득 검사를 제거하면 작업 진입 1회 단언에 실패한다.

### 요약

AC 11개 중 — ✅ 10 / ⚠️ 1 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [수동 확인] `Header·StudioHeader` — 360px 폭에서 각 헤더에 미읽음 100개를 따로 준비하고 종과 99+가 보이며 같은 목록이 화면 안에 열리는지 확인해 위 좁은 화면 확인 절에 결과를 남긴다.

### 가짜 테스트 목록

발견하지 못했다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md`로 검증·기록 절차를 확인했다. 이슈 본문은 전달받은 11개 항목을 사용했다.
2. `rg -n`으로 viewer·spec-fixed의 절과 test-scenarios의 ② 경계 규칙을 찾고 `git status -sb`, `Get-Date -Format yyyy-MM-dd`로 브랜치와 날짜를 확인했다.
3. `Get-Content -Encoding UTF8`로 viewer 198~236행, spec-fixed 312~365행, .claude/harness.json을 차례로 읽고 `git diff --name-only main...HEAD`로 변경 파일을 확인했다.
4. `rg -n`으로 문서 절과 테스트 메서드를 찾고 `Get-Content -Encoding UTF8`로 이 문서 144행 이후, NotificationIntegrationTest, NotificationMapper.xml, FollowMapper.xml, V31, NotificationService, NotificationPurger를 읽어 실패 예상 메서드를 정했다.
5. `rg -n`으로 dev-setup과 TestcontainersConfiguration의 실행별 사용자 분리를 확인하고 `Get-ChildItem backend -Name`으로 복사 대상을 확인했다.
6. `Copy-Item`으로 임시 복사 후 `gradlew.bat test --tests "NotificationIntegrationTest*" --console=plain`을 실행했다. 첫 실행은 `nginx.conf ... doesn't exist`로 중단됐다. `rg -n 'inputs|\.\./' backend/build.gradle.kts`로 57행의 필수 입력을 찾아 복사했다.
7. 임시 복사에서 `Set-MutantLine`으로 지정 행만 바꾸고 위 Gradle 명령과 `Get-Content -Encoding UTF8`로 결과 XML을 확인했다. 각 회차 뒤 원본 main 소스를 다시 복사했다. 아래 7회는 각 38개 실행, 모두 종료 1이다.

| 순서와 제거한 조건 | 실행 전 실패 예상 메서드 | 실제 실패 |
| --- | --- | --- |
| 1. V31 두 기본 키와 알림의 방송 기록 외래 키 | constraints, race | 301행 예외 없음, 292행 expected 1L but was 2L |
| 2. 방송 기록 기본 키와 참조 외래 키 | constraints | 303행 예외 없음 |
| 3. 알림 기본 키 | constraints | 301행 예외 없음 |
| 4. 알림의 방송 기록 외래 키 | constraints | 307행 예외 없음 |
| 5. 생성 트랜잭션, 삭제 잠금 검사, 미읽음 조건, 재활성화 시각 보존 | retryFailed, independent, compete, repeatRead, repeat | 352·368행 expected 0L but was 1L, 668행 TooManyActualInvocations, 484행 null 대신 시각, 592행 기존 시각 변경 |
| 6. 읽음과 끄기의 회원 조건 | isolation, retain, enabledOnly | 426행 B 목록 비어 있음, 546행 true 대신 false, 202행 수신자 없음 |
| 7. 읽음 대상 방송 번호 제한 | lateIds, snapshot, minimum | 473행 expected 2 but was 0, 457행 ID 목록 비어 있음. minimum은 대상 회원의 알림이 없어 통과 |

8. `git diff --stat -- src` 출력 없음. 원본에서 `gradlew.bat test --tests "NotificationIntegrationTest*" --tests "NotificationMigrationTest*" --console=plain` 성공.
9. 예상과 달랐던 7번 변이를 단독 재실행해 lateIds, snapshot만 다시 실패했다. 원본 diff 없음, 같은 Gradle 명령은 UP-TO-DATE였다. `npx.cmd vitest run NotificationBell.test.tsx Header.test.tsx FollowButton.test.tsx` 32개 통과.
10. `Get-Content -Encoding UTF8`로 NotificationBell·FollowButton과 각 테스트, NotificationMigrationTest, NotificationScheduler, NotificationController를 읽었다. `rg -n`의 중괄호 경로가 PowerShell 파싱 오류라 두 헤더 경로를 각각 적어 재실행했다. 헤더 연결과 ChannelPage 테스트, follow 호출부, 좁은 화면 기록을 확인했다. notifications.ts, FollowService도 읽었다.
11. `git diff --stat -- src` 출력 없음. 원본 Gradle 명령에 `--rerun-tasks`를 추가해 재실행했다. XML 기준 생성 14, 목록 14, 삭제 2, 설정 8, 이관 1 모두 통과했다. `npx.cmd vitest run ChannelPage.test.tsx` 47개 통과.
12. `rg -n '360px|미확인|## AC 검증' docs/result/scenarios/issue-175.md`와 `git status -sb`로 최종 확인했다. 수동 결과 미기록, 기존 검증 절 없음, 소스 변경 없음.

---

## AC 검증 (재검증 2026-12-24)

> `harness:ac-verifier` 출력 원문 (2026-12-24). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 7 — 두 헤더의 숫자와 알림함, 좁은 화면과 비로그인

✅ 충족

- 테스트 ✅ — 첫 검증의 `NotificationBell.test.tsx:95~108,174~182,201~234`, `NotificationIntegrationTest.java:499~504,531~538,605~611` 결과를 유지한다. 99와 100의 표시, 탭 복귀, 비로그인 시 종 숨김과 API 5개의 401을 확인했다.
- 구현 — `Header.tsx:147`, `StudioHeader.tsx:46`, `NotificationBell.tsx:28~48,120~134`, `NotificationMapper.xml:63~66`.
- 수동 확인 ✅ — 첫 검증 때 없던 결과가 이 문서 178~180행에 추가됐다. `backend/build/measure175/mobile.tsx:5~12,19~32`는 로그인·미읽음 100건·목록 응답을 모의로 제공하고 실제 두 헤더와 스타일을 렌더링한다. `mobile/layout.png`의 각 360px 화면에서 두 종과 99+, 열었을 때 동일한 채널·새 알림·테스트 방송·시작 시각이 잘리지 않고 보인다.
- 좌표 근거 — `mobile/check175.out`은 0바이트였다. `mobile/hits175.out:2~9`의 첫 배열에 두 화면의 측정값이 있다. 일반 헤더의 종과 숫자는 각각 260~304px, 275.3~304px이고 스튜디오는 248~292px, 263.3~292px이다. 두 목록 모두 10~352px이고 링크 표시 폭과 스크롤 폭은 324px로 같다. 두 번째 배열의 9점 검사에서 두 헤더 모두 버튼·숫자·링크는 true, SVG 단독은 false였다. SVG의 모든 점이 SVG 자체에 닿지는 않지만, 종 그림은 캡처에서 보이고 버튼의 모든 검사점은 버튼 안에 닿았다. 이 확인은 화면 배치에 한정한다.

### 요약

재검증 AC 1개 중 — ✅ 1 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음. 첫 검증에서 제안한 360px 확인을 완료했다.

### 가짜 테스트 목록

발견하지 못했다.

### 실행한 명령 목록

1. `git status -sb`, `Get-Date -Format yyyy-MM-dd`, `rg -n '360px|## AC 검증' docs/result/scenarios/issue-175.md`, `Get-ChildItem backend/build/measure175 -Recurse -Include layout.png,check175.out,hits175.out,mobile.tsx`로 문서 변경과 증거 파일 크기를 확인했다.
2. `view_image`로 layout.png의 네 화면을 확인했다. 종과 숫자, 알림 항목이 보였다.
3. `Get-Content -Encoding UTF8`로 mobile.tsx와 hits175.out을 차례로 확인했다. 실제 헤더 사용, 모의 응답, 양쪽 좌표와 클릭 영역 검사 결과를 대조했다.
4. `Get-Content -Encoding UTF8 backend/build/measure175/mobile/check175.out`은 출력이 없었다. `Get-ChildItem backend/build/measure175/mobile -Name`과 `git diff --stat -- backend/src frontend/src`로 파일 목록과 소스 변경 없음을 확인했다. 시나리오 181~185행에서 좁은 화면 절의 끝을 확인했다.

나머지 AC는 첫 검증 판정을 유지한다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-24). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조
- ✅ broadcast_notice·notification·follow.notify_since와 방송 시작·미읽음·방송별 회원 색인 — backend/src/main/resources/db/migration/V31__create_notification.sql
- ✅ V7의 지우기 잠금용 Redis 키 notification:purge:lock — backend/src/main/java/com/livestream/notification/NotificationPurger.java
- ✅ GET /api/me/notifications, GET /api/me/notifications/unread, PUT /api/me/notifications/read — backend/src/main/java/com/livestream/notification/NotificationController.java
- ✅ PUT·DELETE /api/channels/{channelId}/follow/notifications와 기존 팔로우 조회의 notifying — FollowController.java, FollowService.java, FollowMapper.java, FollowMapper.xml, FollowStatusResponse.java
- ✅ NOT_FOLLOWING 409 — ErrorCode.java
- ✅ 일반·스튜디오 헤더의 알림함 — Header.tsx, Header.module.css, StudioHeader.tsx
- ✅ 채널 알림 상태·설정·아이콘 — FollowButton.tsx, ChannelPage.module.css, icons.tsx, api/follows.ts
- ✅ 조회 대역의 메서드와 응답 변경, 기존 단언 유지 — backend/src/test/java/com/livestream/follow/FollowControllerTest.java
- ✅ 승인된 버튼 이름 변경 2곳과 응답 준비 변경. 기존 표시·숨김 단언을 유지하고 팔로우 뒤 켜짐 확인을 추가 — frontend/src/pages/ChannelPage.test.tsx
- ✅ 팔로우 응답에 notifying만 추가 — frontend/src/components/ChatPanel.test.tsx, frontend/src/components/DonateButton.test.tsx, frontend/src/pages/LivePlayer.test.tsx
- ✅ 미읽음 번호 조회 대역만 추가 — frontend/src/components/Header.test.tsx
- ✅ 승인된 첫 조회의 전체 미읽음 번호와 읽음 요청 변경 — docs/result/prd/viewer.md

### 🔴 1 — 선별 뒤 10분이 지난 방송에도 알림이 생긴다
- 위치: `backend/src/main/java/com/livestream/notification/NotificationScheduler.java:37-40`, `backend/src/main/resources/mapper/notification/NotificationMapper.xml:23-27`
- 상황: 실패했던 방송이 시작 9분 59초에 후보로 뽑힌 뒤, 앞 방송 처리에 2초가 걸리면 시작 10분 1초에 이 방송의 알림도 저장한다.
- 근거: 작업 시작 시각으로 후보 전체를 한 번만 걸러 낸다. 실제 생성 시 INSERT의 조건은 방송 번호뿐이라 V7의 재시도 기한을 넘겨도 기록과 알림이 모두 생긴다.
- 제안 시나리오: - [ ] [경계] `run` — should skip an expired broadcast when a latch pauses the worker after candidate selection at nine minutes and fifty nine seconds until the database clock passes ten minutes

### 🔴 2 — 소수 방송 번호로 다른 번호의 알림을 읽음 처리한다
- 위치: `backend/src/main/java/com/livestream/notification/NotificationController.java:36-41`, `backend/src/main/resources/mapper/notification/NotificationMapper.xml:68-71`
- 상황: 7번 알림을 읽지 않은 회원이 PUT /api/me/notifications/read에 `{"broadcastIds":[7.9]}`를 보내면 배열에 없는 7번의 read_at이 저장된다.
- 근거: Jackson 2.21.7의 ACCEPT_FLOAT_AS_INT 기본값은 true이고 Long 변환에서 소수점을 버린다. 이 프로젝트에 해당 변환을 차단하는 설정이 검색되지 않았다. 검증은 변환된 7에 대해 양수인지만 확인한다. V7은 요청 배열에 들어 있는 방송 번호만 변경하도록 정했다.
- 제안 시나리오: - [ ] [예외] `markRead` — should return INVALID_INPUT and leave broadcast seven unread when the request contains the fractional ID 7.9

### 🔴 3 — 다른 탭이 먼저 읽으면 더 보기에서 새 알림 표시가 사라진다
- 위치: `frontend/src/components/NotificationBell.tsx:80-92,128`, `backend/src/main/java/com/livestream/notification/NotificationService.java:61`
- 상황: 두 탭이 모두 미읽음 21건을 조회한 뒤 A가 먼저 읽음 처리한다. B의 읽음 응답은 null이다. B에서 첫 20건은 새것으로 보이지만 더 보기를 누르면 21번째에는 표시가 없다.
- 근거: 첫 조회로 받은 미읽음 번호 전체를 읽음 요청에만 쓰고 버린다. B는 응답으로 받은 null만 기억하므로 다음 묶음의 21번째에 저장된 A의 시각을 구분하지 못한다. B가 열었을 때의 미읽음 번호를 닫을 때까지 보존하면 구분할 수 있다.
- 제안 시나리오: - [ ] [경계] `NotificationBell` — should highlight item twenty one on the next page when a deferred mark returns null after another tab marks all twenty one IDs from the first snapshot

### 🔴 4 — 늦게 도착한 빈 목록이 탭 복귀 때 갱신한 숫자를 없앤다
- 위치: `frontend/src/components/NotificationBell.tsx:28-31,38-40,80-89`
- 상황: 알림함을 열어 미읽음이 없던 시점의 첫 응답이 대기하는 동안 다른 탭으로 갔다가 새 알림이 생긴 뒤 돌아온다. 복귀 조회에서 1이 보인 뒤 앞선 목록이 도착하면 0이 된다. 새 알림은 서버에 그대로 남아 있다.
- 근거: 첫 응답이 오면 숫자 조회의 순번을 무조건 올리고 0으로 덮는다. 읽을 번호가 없으면 즉시 반환해 복귀 조회가 먼저 도착했든 아직 대기 중이든 그 결과를 잃는다.
- 제안 시나리오: - [ ] [경계] `NotificationBell` — should keep the new unread badge when a deferred empty first page resolves after a tab return lookup reports one new ID

### 🔴 5 — 설정 저장 전에 시작한 상태 조회가 성공한 변경을 화면에서 되돌린다
- 위치: `frontend/src/pages/FollowButton.tsx:25-30,43-47,77-86`
- 상황: 켜져 있던 채널에 다시 들어와 캐시가 보이고 이전 상태를 재조회 중이다. 알림 끄기가 성공한 뒤 앞선 조회의 notifying=true가 늦게 도착하면 서버에서는 꺼져 있지만 버튼은 다시 켜진 것으로 보인다. 다음 클릭도 끄기를 요청한다.
- 근거: 기존 데이터가 있으면 재조회 중에도 종을 누를 수 있다. 저장 성공 시 setQueryData만 호출하므로 진행 중인 조회가 나중에 같은 키의 값을 덮는다. 사용 중인 Query 구현에서도 수동 갱신은 조회를 취소하지 않고, 조회 완료 시 setData를 호출한다.
- 제안 시나리오: - [ ] [경계] `FollowButton` — should keep the bell muted when a deferred status refetch started with cached notifications enabled resolves with the old value after disabling succeeds

### 요약

🔴 5 / 🟡 0 / ⚪ 0 · 범위 ❌ 0

### 판단하지 않은 것

- SSE 연결과 실시간 안내는 #176에서 다룬다.
- AC 충족과 1만 명 측정은 앞 단계의 검증 대상이다. 이번 리뷰는 정적 검토와 고정 버전 구현 확인으로 진행했고 테스트와 재현을 실행하지 않았다.
- 비밀값·의존성 취약점·로그의 개인정보는 보안 점검 대상이다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` — 리뷰 범위와 출력 형식 확인
2. `Get-Content -Raw -Encoding UTF8 .claude/harness.json` — 운영·생성 파일 경로와 문서 설정 확인
3. `rg -n '^## |^### .*V7' docs/result/prd/viewer.md` — V7 위치 확인
4. `Get-Content -Encoding UTF8 docs/result/prd/viewer.md | Select-Object -Skip 197 -First 113` — 재시도·읽음·정리·표시 기준 확인
5. `rg -n '^## |^### .*방송 시작 알림' docs/result/spec-fixed.md` — 사양 7절 확인
6. `Get-Content -Encoding UTF8 docs/result/spec-fixed.md | Select-Object -Skip 331 -First 34` — 방송 알림 대상·보관·실패 기준 확인
7. `git status --short --branch; Get-Date -Format yyyy-MM-dd; git diff main...HEAD --stat; git diff --name-status main...HEAD` — 검토 브랜치·날짜·변경 파일 및 기존 파일 구분 확인
8. `rg -n '^## |^### ' docs/result/scenarios/issue-175.md` — 시그니처·위험·준비 코드 절 확인, 기존 코드 리뷰 없음
9. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-175.md | Select-Object -Skip 9 -First 41` — 공개 API·함수·오류와 제외 범위 확인
10. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-175.md | Select-Object -Skip 128 -First 15` — 승인된 버튼 이름 변경과 준비 코드 대조 대상 확인
11. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-175.md | Select-Object -Skip 165 -First 32` — 경합·조회 순서 및 좁은 화면·색인 기록 확인
12. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-175.md | Select-Object -Skip 224 -First 6` — Green의 6개 테스트 준비 변경 확인
13. `rg -n '^## |^### ' docs/conventions.md` — 계층·장치 절 확인
14. `Get-Content -Encoding UTF8 docs/conventions.md | Select-Object -Skip 4 -First 79` — 트래픽 경로·패키지·마이그레이션·프론트 규칙 확인
15. `rg -n '준비 코드만 고칠 때|^## ' C:\tdd-harness\skills\tdd-green\SKILL.md` — 준비 코드 판정 기준 위치 확인
16. `Get-Content -Encoding UTF8 C:\tdd-harness\skills\tdd-green\SKILL.md | Select-Object -Skip 113 -First 15` — 단언·이름·입력 변경 제한 확인
17. `git diff --diff-filter=M main...HEAD -- backend/src/test/java/com/livestream/follow/FollowControllerTest.java` — 응답 준비만 교체
18. `git diff --diff-filter=M main...HEAD -- frontend/src/pages/ChannelPage.test.tsx` — 팔로우 대역과 승인된 버튼 이름 2곳 변경 확인
19. `git diff --diff-filter=M main...HEAD -- frontend/src/components/ChatPanel.test.tsx` — 준비한 팔로우 상태만 확장
20. `git diff --diff-filter=M main...HEAD -- frontend/src/components/DonateButton.test.tsx` — 준비한 팔로우 상태만 확장
21. `git diff --diff-filter=M main...HEAD -- frontend/src/pages/LivePlayer.test.tsx` — 준비한 팔로우 상태만 확장
22. `git diff --diff-filter=M main...HEAD -- frontend/src/components/Header.test.tsx` — 미읽음 대역 추가 확인
23. `$n = 0; Get-Content -Encoding UTF8 backend/src/main/resources/db/migration/V31__create_notification.sql | ForEach-Object { $n++; "$n $_" }` — 기존 팔로우 채우기·PK·색인 확인
24. `$n = 0; Get-Content -Encoding UTF8 backend/src/main/resources/mapper/notification/NotificationMapper.xml | ForEach-Object { $n++; "$n $_" }` — 방송 선별·같은 시점 조회·읽음·정리 SQL 확인
25. `$n = 0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/notification/NotificationService.java | ForEach-Object { $n++; "$n $_" }` — 방송별 트랜잭션·읽음 시각 및 분할 처리 확인
26. `$n = 0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/notification/NotificationScheduler.java | ForEach-Object { $n++; "$n $_" }` — 회차별 선별과 실패 격리 및 시간 제한 적용 위치 확인
27. `$n = 0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/notification/NotificationPurger.java | ForEach-Object { $n++; "$n $_" }` — 잠금 만료·삭제 단위·주기 확인
28. `$n = 0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/notification/NotificationMapper.java | ForEach-Object { $n++; "$n $_" }` — SQL 바인딩·타입 확인
29. `$n = 0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/notification/NotificationController.java | ForEach-Object { $n++; "$n $_" }` — 회원 식별·요청 유효성 확인
30. `$n = 0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/notification/NotificationItem.java | ForEach-Object { $n++; "$n $_" }` — 목록 항목 시각 타입 대조
31. `$n = 0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/notification/NotificationPage.java | ForEach-Object { $n++; "$n $_" }` — 첫 응답 배열 확인
32. `$n = 0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/notification/ReadResponse.java | ForEach-Object { $n++; "$n $_" }` — 읽음 응답 확인
33. `$n = 0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/notification/UnreadResponse.java | ForEach-Object { $n++; "$n $_" }` — 숫자 조회 응답 확인
34. `$n = 0; Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/follow/FollowService.java | ForEach-Object { $n++; "$n $_" }` — 설정 변경·자기 채널·팔로우 상태 검사 확인
35. `$n = 0; Get-Content -Encoding UTF8 backend/src/main/resources/mapper/follow/FollowMapper.xml | ForEach-Object { $n++; "$n $_" }` — 켜기 반복과 동시 설정 SQL 확인
36. `git diff --diff-filter=M main...HEAD -- backend/src/main/java/com/livestream/follow/FollowController.java` — 설정 API·상태 응답 확인
37. `git diff --diff-filter=M main...HEAD -- backend/src/main/java/com/livestream/follow/FollowMapper.java` — SQL 인자 이름 대조
38. `git diff --diff-filter=M main...HEAD -- backend/src/main/java/com/livestream/follow/FollowStatusResponse.java` — notifying 추가 확인
39. `git diff --diff-filter=M main...HEAD -- backend/src/main/java/com/livestream/common/error/ErrorCode.java` — 409 코드 확인
40. `$n = 0; Get-Content -Encoding UTF8 frontend/src/components/NotificationBell.tsx | ForEach-Object { $n++; "$n $_" }` — 숫자 조회 순서·열기/닫기·읽음·회원별 격리 확인
41. `$n = 0; Get-Content -Encoding UTF8 frontend/src/pages/FollowButton.tsx | ForEach-Object { $n++; "$n $_" }` — 토글·실패·캐시 갱신 경로 확인
42. `$n = 0; Get-Content -Encoding UTF8 frontend/src/api/notifications.ts | ForEach-Object { $n++; "$n $_" }` — 읽음 ID·경로·응답 타입 확인
43. `git diff --diff-filter=M main...HEAD -- frontend/src/api/follows.ts` — 채널 설정 전송 방식 확인
44. `git diff --diff-filter=M main...HEAD -- frontend/src/components/Header.tsx` — 일반 헤더 회원 분기 확인
45. `git diff --diff-filter=M main...HEAD -- frontend/src/components/StudioHeader.tsx` — 스튜디오 헤더 회원 분기 확인
46. `git diff --diff-filter=M main...HEAD -- frontend/src/components/Header.module.css` — 좁은 화면에서 헤더 폭과 검색 동작 변경 확인
47. `$n = 0; Get-Content -Encoding UTF8 frontend/src/components/NotificationBell.module.css | ForEach-Object { $n++; "$n $_" }` — 뱃지·팝업 위치 및 스크롤 확인
48. `git diff --diff-filter=M main...HEAD -- frontend/src/pages/ChannelPage.module.css` — 종 버튼 상태와 안내 문구 스타일 확인
49. `git diff --diff-filter=M main...HEAD -- frontend/src/components/icons.tsx` — 음소거 아이콘 적용 확인
50. `rg -n 'ACCEPT_FLOAT_AS_INT|accept-float-as-int|CoercionConfig|CoercionInputShape|ObjectMapper|Jackson2ObjectMapperBuilderCustomizer' backend/src/main` — Long 변환을 엄격하게 제한하는 별도 설정이 검색되지 않음
51. `rg -n 'jackson-databind' backend/gradle.lockfile` — 잠금 파일에서 사용 Jackson 버전 확인
52. `$jar = (Get-ChildItem "$HOME\.gradle\caches\modules-2\files-2.1\com.fasterxml.jackson.core\jackson-databind\2.21.7" -Recurse -Filter 'jackson-databind-2.21.7.jar' | Select-Object -First 1).FullName; & "$HOME\.jdks\liberica-21.0.7\bin\javap.exe" -classpath $jar -c -p com.fasterxml.jackson.databind.DeserializationFeature | Select-String 'String ACCEPT_FLOAT_AS_INT' -Context 0,4` — Jackson 2.21.7 소수→정수 기본 허용 여부 확인
53. `$jar = (Get-ChildItem "$HOME\.gradle\caches\modules-2\files-2.1\com.fasterxml.jackson.core\jackson-databind\2.21.7" -Recurse -Filter 'jackson-databind-2.21.7.jar' | Select-Object -First 1).FullName; & "$HOME\.jdks\liberica-21.0.7\bin\javap.exe" -classpath $jar -c -p com.fasterxml.jackson.databind.deser.std.StdDeserializer | Select-String 'Long _parseLong\(' -Context 0,45` — 소수 노드에서 _checkFloatToIntCoercion 호출 확인
54. `rg -n -i 'accept.float.as.int|float.*int|jackson[.:]|coercion' backend/src/main/resources backend/src/main/java/com/livestream/common` — 공통 설정·리소스에서 소수 거부 설정이 검색되지 않음
55. `rg -n "new QueryClient\(|staleTime|refetchOnWindowFocus|FollowButton|\['follow', channelId\]" frontend/src -g '!*.test.*'` — 팔로우 조회 캐시 공유와 재조회 조건 확인
56. `rg -n 'setData\(|manual|onFocus\(|shouldFetchOnWindowFocus|cancelRefetch|this.setData' frontend/node_modules/@tanstack/query-core/src/query.ts` — 사용 중인 Query의 포커스 재조회와 수동 캐시 갱신·응답 적용 경로 확인
57. `rg -n "shouldFetchOnWindowFocus|function shouldFetchOn\(|value !== false|refetchOnWindowFocus" frontend/node_modules/@tanstack/query-core/src/queryObserver.ts` — 옵션 미지정 시 오래된 쿼리 재조회 조건 확인
58. `rg -n 'markRead|NotificationBell|FollowButton|10 minutes|10분' docs/result/scenarios/issue-175.md -g '*.md' | Where-Object { $_ -match '^(5[1-9]|[6-9][0-9]|1[01][0-9]|12[01]):' }` — 검토 시나리오와 중복 여부 및 명시한 오류 경계 확인
59. `$jar = (Get-ChildItem "$HOME\.gradle\caches\modules-2\files-2.1\com.fasterxml.jackson.core\jackson-databind\2.21.7" -Recurse -Filter 'jackson-databind-2.21.7.jar' | Select-Object -First 1).FullName; & "$HOME\.jdks\liberica-21.0.7\bin\javap.exe" -classpath $jar -c -p com.fasterxml.jackson.databind.deser.std.StdDeserializer | Select-String '119:.*getLongValue|119:.*getValueAsLong|117:.*getLongValue|117:.*getValueAsLong' -Context 1,2` — Long 변환 분기의 정수 추출 명령 확인
60. `rg -n 'jackson-core:' backend/gradle.lockfile` — JSON 파서 버전 확인
61. `$jar = (Get-ChildItem "$HOME\.gradle\caches\modules-2\files-2.1\com.fasterxml.jackson.core\jackson-core\2.21.7" -Recurse -Filter 'jackson-core-2.21.7.jar' | Select-Object -First 1).FullName; & "$HOME\.jdks\liberica-21.0.7\bin\javap.exe" -classpath $jar -c -p com.fasterxml.jackson.core.base.ParserBase | Select-String 'd2l|f2l' -Context 3,2` — d2l 절삭 명령 확인

### 결함 처리

Oracle 통합 테스트 40개 중 2개, 화면 테스트 22개 중 3개가 수정 전에 실패했다. 아래 다섯 시나리오의 단언을 유지하고 수정 후 같은 범위를 다시 실행해 40개와 22개가 모두 통과했다.

| 리뷰 | 재현 조건 | 수정 전 → 후 | 조치 |
| --- | --- | --- | --- |
| 🔴 1 | 9분 59초 후보 조회를 확인하고 작업을 멈춘 뒤 Oracle 시각이 10분을 넘으면 재개 | 방송 기록 1건 → 0건, 수정 후 수신자 0명 | 저장 SQL에서도 시한을 검사하고 기록이 없으면 전달하지 않는다. |
| 🔴 2 | 7.9와 실제 생성된 방송 번호에 .9를 붙여 읽음 요청 | HTTP 200, 미읽음 0건 → 400 INVALID_INPUT, 미읽음 1건 | 해당 요청에서 정수 토큰만 받는다. |
| 🔴 3 | 21개를 요청한 뒤 다른 탭이 먼저 처리해 읽음 시각이 null로 돌아오는 응답을 지연시켰다. 다음 묶음에는 다른 탭의 시각을 담았다. | 새 알림 표시 20개 → 21개 | 닫을 때까지 첫 조회의 미읽음 번호도 기억한다. |
| 🔴 4 | 탭 복귀 조회가 1을 표시한 뒤 앞선 빈 목록을 반환 | 숫자 사라짐 → 1 유지 | 목록 요청 뒤 시작한 숫자 조회를 보호한다. |
| 🔴 5 | 상태 재조회가 진행 중인 것을 확인하고 끄기 성공 뒤 이전 상태를 반환 | 캐시의 notifying true → false, 수정 후 버튼도 꺼짐 | 저장 성공 시 해당 채널의 진행 중인 조회를 취소하고 캐시를 바꾼다. |

기존 savedTitle 테스트에서 한 시간 전 방송을 지금 생성하면 기한에 걸려 두 제목 중 하나만 남았다. 첫 방송의 준비 시각을 5분 전 시작·4분 전 종료로 바꿨다. 이 테스트는 후보 선별을 거치지 않고 생성 서비스를 직접 호출한다. 이름 두 건, 저장한 제목과 기본 제목, 시작 시각 단언은 그대로다.

## 리팩터

생략 — 리뷰 🟡 0

## 보안 점검

- 🔴 즉시 수정 0건. Java·테스트 컴파일과 TypeScript 빌드 모드 검사 통과. npm audit 0건. Trivy는 기존 예외 적용 후 7건(고유 CVE 6건)으로 처음에 종료 1이었다.
- 🟡 권장 수정 0건.
- ⚪ 기존 대장 8건은 재검토일 2027-03-10 전이다. backend/.trivyignore.yaml에 적힌 Spring 뷰·보안 설정·로그 직렬화·서버 종류와 테스트 전용 의존성의 조건이 이번 변경에 없다. 예외 수가 3건을 넘는다.
- ⚪ 새 경고는 아래와 같다. Gradle runtimeClasspath에 포함되지만 공지에 적힌 사용 조건이 없다. 해당 기능 도입 전 또는 2027-03-10에 재검토하고 패치 적용 뒤 예외를 제거한다.

| backend/gradle.lockfile 줄 | 경고와 의존 경로 | 판정 근거 |
| --- | --- | --- |
| 59 | [47857](https://spring.io/security/cve-2026-47857/)·[47863](https://spring.io/security/cve-2026-47863/) MEDIUM, starter-data-redis → lettuce-core → reactor-core 3.7.19 | 운영 코드와 Lettuce 6.6.0, Spring Data Redis·Commons 3.5.13 클래스에서 windowTimeout·bufferTimeout 호출을 찾지 못했다. |
| 157 | [59273](https://spring.io/security/cve-2026-59273/) MEDIUM, starter-security → spring-security-web 6.5.11 | ELRequestMatcher에 요청을 바인딩하는 코드가 없다. |
| 154, 157 | [59276](https://spring.io/security/cve-2026-59276/) MEDIUM, starter-security → spring-security-web·core 6.5.11 | SecurityConfig.java 79행은 BCrypt다. Digest 필터, KeyBasedPersistenceTokenService, Password4j, InMemoryOAuth2AuthorizationService를 쓰지 않는다. |
| 161 | [59282](https://spring.io/security/cve-2026-59282/) HIGH, starter-web → spring-beans 6.2.19 | 사용자가 지정한 필드 경로로 자동 확장 목록을 바인딩하지 않는다. 알림 번호는 JSON 본문을 역직렬화한다. |
| 173 | [59313](https://spring.io/security/cve-2026-59313/) Trivy CRITICAL, Spring LOW, starter-web → spring-webmvc 6.2.19 | 함수형 RouterFunction·ServerResponse.sse 경로가 없다. #176에서 SSE 도입 전 다시 확인한다. |

운영 코드·성능 스크립트에서 비밀값과 클라이언트 공개 접두사, 콘솔 출력을 확인했다. 성능 스크립트의 비밀번호는 환경변수 또는 빈 값이다. 작업 트리와 브랜치에 .env 변경은 없다. NotificationScheduler는 방송 번호·건수·시간과 실패 예외를 기록하며 가입 정보나 요청 본문을 직접 기록하지 않는다. 세션 쿠키와 비밀번호 저장은 변경하지 않았다. 로그인 회원으로 조회·변경하고 번호의 형식과 범위를 검사한다. 읽을 수 없는 본문은 GlobalExceptionHandler.java 43~44행에서 INVALID_INPUT으로 응답한다.

승인된 6개 CVE를 backend/.trivyignore.yaml에 2027-03-10 만료로 추가했다. 기존 8건의 내용은 그대로이며 총 14건이다. 최초 Trivy JSON의 CVE와 패키지·버전 조합 7개가 추가한 예외와 정확히 일치했다. 재검사 결과 npm audit 0건, Trivy 0건(기한부 예외 적용 후)으로 모두 종료 0이다.

전체 서버 빌드·테스트 1,444개(건너뜀 0), 프런트 린트·빌드·테스트 617개와 perf lint 통과. 예외 대장 변경 뒤 재검증에서 Gradle은 같은 소스의 테스트 결과를 재사용했다(UP-TO-DATE). MyPointsPage.tsx 148·159행 경고와 Vite의 500kB 초과 경고가 남았다.

전체 검증: {verify} 통과, 코드 지문 e80f317c17a5636a3ac59eea3e9c779fc15a4ce4
