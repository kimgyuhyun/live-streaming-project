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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-02). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — 채널 A의 두 서버 연결이 1,000P 후원 알림을 받는다

✅ 충족

- 테스트는 `should deliver the committed donation payload on both chat servers only for its channel` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:415`)이다.
- 같은 Redis를 보는 별도 Spring 컨텍스트 두 개가 채널을 구독한다(같은 테스트 파일 152행과 420–424행). HTTP 201 뒤 두 프레임의 일치, 유형·닉네임·금액·텍스트·배지·시각, 다른 채널의 미수신을 확인한다(426–436행).
- `DonationService.donate` (`backend/src/main/java/com/livestream/donation/DonationService.java:75`)가 커밋 후 `ChatService.publishDonation`을 호출한다. `ChatService.java:109–123`에서 기존 `chat:` 토픽으로 발행하고 `ChatWebSocketHandler.java:134–146`에서 해당 채널의 열린 연결에 원문을 전달한다. 1,000은 전달값 예시이고 후원 가능 금액의 판정은 기존 #73 테스트가 맡는다.

### AC 2 — 보유 포인트가 부족하면 두 연결 모두 알림을 받지 않는다

✅ 충족

- 테스트는 `should send no donation frame on either server when points are insufficient` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:440`)이다.
- 보유 포인트가 없는 실제 회원의 HTTP 409와 `POINT_INSUFFICIENT`를 확인한 뒤, 준비된 두 구독의 수신 큐를 각각 검사한다(442–452행). Red에서 통과한 미발행 조건은 실제 구독과 오류 코드에 대한 단언을 갖는다.
- `DonationService.java:63,75,89`에서 부족 예외가 성공 경로의 콜백 등록보다 먼저 발생한다.

### AC 3 — 원장 쓰기 이후 예외로 롤백하면 알림이 없다

✅ 충족

- 테스트는 `should send no donation frame before or after a rollback following the ledger writes` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:456`)이다.
- 실제 트랜잭션 안에서 후원과 두 원장 행의 결합을 확인한 뒤 특정 예외 인스턴스를 던진다. 같은 예외와 롤백 후 독립 조회 결과 0건, 수신 큐의 미수신을 확인한다(405–411행, 463–472행).
- `DonationService.java:69–80`에서 원장·후원 행을 쓴 뒤 커밋 콜백을 등록한다. 후원 서비스는 `PointRequestCompleter`의 본 처리 트랜잭션에 합류한다(`backend/src/main/java/com/livestream/donation/PointRequestCompleter.java:10,22–26`).
- 커밋 콜백을 즉시 발행으로 바꾼 임시 변이에서 이 테스트가 실패했다. 467행에서 커밋 전 수신 큐에 `DONATION`이 들어와 예외 단언까지 실패했다.

### AC 4 — Redis 발행이 실패해도 201과 원장·후원 기록이 남고 경고를 남긴다

✅ 충족

- 테스트는 `should keep the created response and committed rows and warn when Redis publishing fails` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:477`)이다.
- 실제 요청에서 목표 Redis 토픽의 발행 메서드만 예외를 던지게 한 뒤 201, 후원·송신 원장·수신 원장이 동일 이체에 속한 커밋 행 1건, 실제 로그의 `WARN`을 확인한다(405–411행, 479–487행).
- `ChatService.java:109–120`에서 발행 또는 직렬화 예외를 처리해 경고를 남긴다. 이 경로는 `DonationService.java:75–80`의 DB 커밋 콜백에서 실행된다.

### AC 5 — 같은 키로 성공 응답을 재생하면 알림은 한 번만 나간다

✅ 충족

- 테스트는 `should publish exactly once when the successful donation key is replayed` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:491`)이다.
- 후원을 두 번 실행할 수 있는 2,000P를 준비하여 같은 키·요청으로 두 번 호출한다. 201 응답 본문 일치, 실제 원격 구독의 첫 알림 수신과 다음 프레임 미수신을 확인한다(494–504행).
- `DonationController.java:33–36`은 후원 본 처리를 공급 함수로 넘긴다. `PointRequestGuard.java:29–34`는 재생 결과가 있으면 본 처리 호출 전에 반환한다. 동시 선점의 경계는 기존 #74의 범위다.
- 재생 경로에서도 본 처리를 실행하는 임시 변이에서 이 테스트가 실패했다. 504행에서 미수신이어야 할 두 번째 `DONATION` 프레임을 받았다.

### AC 6 — 직전 5초에 채팅 5개를 보낸 회원의 후원 알림을 전달하고 도배 기록을 유지한다

✅ 충족

- 테스트는 `should notify without changing the chat rate records when five messages fill the window` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:508`)이다.
- 실제 채팅 다섯 건이 도착하고 다음 채팅이 `RATE_LIMITED`인지 확인한다. 후원 알림 수신 뒤 Redis 정렬 집합의 멤버와 점수를 이전 스냅샷과 비교한다(515–528행).
- `ChatService.java:21–43`의 채팅 전송 스크립트는 도배 기록을 관리한다. 후원은 `ChatService.java:109–120`에서 토픽에 직접 발행한다. 제한 미만·초과의 일반 채팅 판정은 기존 #66 테스트가 확인한다.

### AC 7 — 채널 페이지에 1,000P 후원 제목과 선택 메시지가 구별된 행으로 뜬다

✅ 충족

- 테스트는 `should distinguish a formatted donation with a message from ordinary chat`, `should omit the message line when a donation has empty text` (`frontend/src/components/ChatPanel.test.tsx:272,288`)이다. 웹소켓 프레임 수신 뒤 표현된 제목·문구·행 스타일과 빈 메시지일 때 제목만 있는 DOM을 확인한다.
- `frontend/src/pages/ChannelPage.tsx:90`가 실제 `ChatPanel`을 사용한다. `frontend/src/components/useChat.ts:74–84`에서 데이터를 분기하고 `ChatPanel.tsx:66–67`, `ChatDonation.tsx:4–9`, `ChatPanel.module.css:78–91`에서 한국어 천 단위 제목, 선택 메시지, 후원 행 스타일을 제공한다.

### AC 8 — 스튜디오 방송하기 채팅에 같은 후원 알림이 뜬다

✅ 충족

- 테스트는 `should show a viewer donation in the studio chat list` (`frontend/src/pages/StudioBroadcastPage.test.tsx:261`)이다. 스튜디오 페이지가 개설한 웹소켓에 실제 계약과 같은 프레임을 주입하고 채팅 영역에서 제목·메시지를 함께 확인한다(262–270행).
- `frontend/src/pages/StudioBroadcastPage.tsx:83,348–349,378–379`에서 스튜디오 채팅을 올리고 시청자 채팅과 같은 `useChat` 및 `ChatDonation`을 사용한다. 서버 전달은 AC 1의 두 서버 테스트와 함께 확인했다.

### 요약

AC 8개 중 ✅ 8 / ⚠️ 0 / ❌ 0. 시나리오와 추가한 테스트 9개가 일치했다. 백엔드 기본 테스트 결과 XML은 796개 실행, 실패·오류·건너뜀 0개였다. 독립 실행한 프런트 후원 UI 테스트 3개도 통과했다.

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

없음.

### 실행한 명령 목록

1. `Get-Content .claude/harness.json` 및 `Get-Content docs/result/scenarios/issue-75.md`로 설정과 시나리오·Red 기록을 확인했다. `gh issue view 75 --json title,body,url`에서 AC 8개를 확인했다.
2. `rg -n`과 `Get-Content`로 후원 서비스·재생 분기·기존 채팅 토픽과 서버 두 곳의 실제 구독·백엔드 단언·두 화면의 렌더링 경로를 확인했다.
3. `node C:/tdd-harness/scripts/check-scenarios.mjs 75 main...HEAD`에서 시나리오 9개와 테스트 9개의 불일치가 0이었다.
4. `Get-ChildItem backend/build/test-results/test -Filter 'TEST-*.xml'`에 PowerShell XML 합계를 적용해 기본 테스트 결과 796개 및 실패·오류·건너뜀 0개를 확인했다.
5. `npx vitest run src/components/ChatPanel.test.tsx src/pages/StudioBroadcastPage.test.tsx --maxWorkers=1 -t 'formatted donation|donation has empty|viewer donation'`에서 후원 UI 테스트 3개가 통과했다.
6. 지정 JDK 21로 `gradlew.bat --init-script <임시 스크립트> test --tests '*ChatWebSocketIntegrationTest*DonationNotices*'`를 실행했다. 스크립트에서 두 임시 변이 사본과 별도 빌드 출력 디렉터리를 지정했다. 6개 중 두 변이를 겨냥한 테스트만 예상대로 실패했다.
7. `git status --short --branch`와 `git diff --name-only main...HEAD`로 작업 브랜치 및 변경 범위를 확인했다. 임시 변이는 추적 파일이나 기본 테스트 출력을 변경하지 않았다.

## 리팩터링 검토

이번 이슈에서 바뀐 운영 코드 7개를 검토했다. 후원 서비스는 콜백 등록, 채팅 서비스는 기존 토픽의 직렬화와 발행, 화면은 공통 후원 행을 담당한다. 기존 채팅 입력과 연결 처리까지 옮길 이유가 없어 추가 리팩터링 대상은 없었다.

## 보안 점검

- 백엔드 `compileJava compileTestJava`와 프런트 `tsc -b`가 통과했다. `npm audit --json`이 보고한 취약점은 0건이었다.
- 변경한 운영 코드 7개에 비밀값 접두사, 비밀의 클라이언트 공개 변수, 디버그 로그, HTML 직접 삽입이 없었다. `.env` 파일의 변경은 없었다.
- HTTP에서 기존 인증·검증 경로를 거친 후 저장된 닉네임과 정리한 메시지를 쓴다. 경고는 채널 ID와 예외 타입만 기록한다. 두 화면은 닉네임과 메시지를 React 텍스트로 렌더한다.
- 즉시 수정·권장 수정 항목 없음.
