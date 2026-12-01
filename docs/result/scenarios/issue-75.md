# 이슈 #75 — 후원하면 그 방송 채팅에 후원 알림이 뜬다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/75
> PRD: `docs/result/prd/donation.md`
> 상태: Green 완료

## 시그니처

- `DonationService.donate(long memberId, long channelId, long amount, String message): DonationResponse`의 성공 경로에서 `TransactionSynchronization.afterCommit`(DB 커밋을 마친 뒤 실행되는 콜백)을 등록한다. HTTP 계약은 유지한다.
- `ChatService.publishDonation(long channelId, String nickname, long amount, String text): void`는 기존 Redis Pub/Sub(구독 중인 서버에 메시지를 전달하는 기능)의 `chat:{channelId}`에 `DONATION`을 발행한다. `nickname`, `amount`, `text`, `badge: null`, `sentAt`을 포함한다. 발행 실패 시 `WARN`을 남긴다.
- `useChat(channelId)`는 기존 목록에 `DONATION` 프레임을 추가한다. `ChatPanel`과 `StudioChat`은 공통 `ChatDonation({ nickname, amount, text })` 행에서 한국어 천 단위 표시와 선택 메시지를 렌더한다.
- 후원 실패(`POINT_INSUFFICIENT`, HTTP 409)와 저장된 성공 응답의 재생(HTTP 201)은 #74의 기존 처리에 따른다. 알림 때문에 추가되는 HTTP 오류는 없다.
- 근거는 후원 PRD 기술 결정과 확정 사양 8절의 후원 알림이다. 두 화면이 행만 공유하면 각 화면의 채팅 입력과 연결 상태를 함께 개편할 필요가 없다.

## 테스트 시나리오

### 정상

- [x] [정상] `donate` — should deliver the committed donation payload on both chat servers only for its channel
- [x] [정상] `ChatPanel` — should distinguish a formatted donation with a message from ordinary chat
- [x] [정상] `StudioChat` — should show a viewer donation in the studio chat list

### 경계

- [x] [경계] `donate` — should publish exactly once when the successful donation key is replayed
- [x] [경계] `donate` — should notify without changing the chat rate records when five messages fill the window
- [x] [경계] `ChatPanel` — should omit the message line when a donation has empty text

### 예외

- [x] [예외] `donate` — should send no donation frame on either server when points are insufficient
- [x] [예외] `donate` — should send no donation frame before or after a rollback following the ledger writes
- [x] [예외] `donate` — should keep the created response and committed rows and warn when Redis publishing fails

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [예외] `donate` — should send no donation frame on either server when points are insufficient | `backend/src/main/java/com/livestream/donation/DonationService.java:48,64` | #73, #74 |
| [예외] `donate` — should send no donation frame before or after a rollback following the ledger writes | `backend/src/main/java/com/livestream/donation/DonationService.java:34,55` | #73 |

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 서버 두 곳에서 알림 수신 | Oracle·Redis 통합 테스트 | 두 서버의 실제 Redis 구독에서 같은 프레임을 수신하고 다른 채널은 수신하지 않는다. 1,000은 전송 확인용 금액이며 후원 유효성은 기존 테스트가 확인한다. |
| 2. 보유 부족 | Oracle·Redis 통합 테스트 | HTTP 409와 두 서버 모두 미수신을 확인한다. |
| 3. 원장 쓰기 이후 롤백 | Oracle·Redis 통합 테스트 | 외부 트랜잭션에서 원장 쓰기가 실행된 뒤 예외를 주입한다. 커밋 전과 롤백 뒤 모두 미수신을 확인한다. |
| 4. Redis 발행 실패 | Oracle·Redis 통합 테스트 | 목표 채널 발행에만 실패를 주입하여 201 응답, 후원·원장, WARN을 확인한다. |
| 5. 재생 응답 | Oracle·Redis 통합 테스트 | 동일 키 재전송 뒤 첫 알림만 수신한다. #74의 동시 선점 경계는 기존 테스트가 확인한다. |
| 6. 도배 제한 | Oracle·Redis 통합 테스트 | 정확히 제한인 5개를 채우고 후원 뒤 정렬 집합의 멤버와 점수가 동일한지 확인한다. 5보다 작거나 큰 경우의 채팅 판정은 #66 기존 테스트 범위다. |
| 7. 채널 페이지 채팅 | 컴포넌트 테스트 | 채널에서 사용하는 `ChatPanel`에 웹소켓 프레임을 주입하여 1,000P와 메시지, 빈 메시지 생략을 확인한다. |
| 8. 스튜디오 채팅 | 페이지 테스트 | `StudioBroadcastPage`가 연결한 웹소켓에 후원 프레임을 주입한다. |

AC 8개 / 시나리오 9개 / 미커버 0개 / 테스트 아닌 확인 0개. #65~#69의 표시와 입력, 연결 동작은 기존 테스트 전체를 다시 실행해 확인한다.

## Red 기록

- 백엔드 전체 796개 중 #75 통합 테스트 4개만 기대대로 실패했다. 두 서버 수신·재생·도배 제한 시나리오는 `WebSocket message`가 없었고, Redis 실패 시나리오는 `WARN`이 없었다.
- 프런트 전체 268개 중 3개가 후원 행 제목을 찾지 못해 기대대로 실패했다. 기존 265개는 통과했다.
- 새 진입점의 서명이 필요한 테스트가 없어 stub을 만들지 않았다. 백엔드는 컨테이너 시작 시간을 줄이기 위해 통합 테스트 묶음을 한 번에 실행했다.

### 기존 구현으로 통과

- `should send no donation frame on either server when points are insufficient` — `backend/src/main/java/com/livestream/donation/DonationService.java:48,64`
- `should send no donation frame before or after a rollback following the ledger writes` — `backend/src/main/java/com/livestream/donation/DonationService.java:34,55`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음
