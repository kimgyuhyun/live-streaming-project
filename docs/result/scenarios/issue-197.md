# 이슈 #197 — 방송에 들어오면 최근 채팅 50개가 보인다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/197
> PRD: `docs/result/prd/chat.md`
> 담당: 미지정 · 선행: 없음
> 상태: 시나리오 승인
> 승인 범위: PR 생성까지

## 시그니처

### 관련 ADR과 저장 구조

C6의 최근 채팅 단계와 C8을 따른다. Redis 스트림(순번을 붙여 쌓는 목록) `chat:log:{방송ID}`에 type, memberId, nickname, text, badge, 후원 amount를 남긴다. HIDE는 type과 memberId만 쓴다. 정확히 마지막 100개를 보관한다. 채널별 실시간 구독을 마친 뒤 서버별로 읽기를 묶어 늦게 들어온 연결은 다음 조회로 넘긴다. 연결별 조회는 동시 입장 때 Redis에 요청이 몰린다.

### 타입

- `ChatService.send(long channelId, long memberId, String sessionId, String text, boolean streamer): ChatSendResult`, `publishDonation(long channelId, long broadcastId, long memberId, String nickname, long amount, String text): void`, `publishHide(long channelId, long memberId): void`
- `ChatService.recent(long channelId): Optional<String>`은 비어 있거나 UTF-8 기준 65536바이트 이하인 JSON 한 건을 돌려준다. `ChatWebSocketHandler.afterConnectionEstablished(WebSocketSession session): void`가 가상 스레드로 읽는다.
- `ChatHandshakeInterceptor.beforeHandshake(...): boolean`은 `GET /ws/chat?channelId=…&recent=true`에만 recent 속성을 넣는다. 실시간 CHAT·DONATION·HIDE는 선택 문자열 id(밀리초-순번)를 추가한다. `RECENT`의 messages는 id와 sentAt(번호의 밀리초)이 있는 CHAT·DONATION 배열이다.
- `BroadcastService.openChat(long channelId, long broadcastId, boolean started): void`, `closeChat(long channelId, String generation): void`가 같은 방송 재등록은 유지하고 교체·종료 시 해당 스트림을 지운다.
- `useChat(channelId: number, recent?: boolean)`은 기존 반환값을 유지한다. 기본값은 false다. ChatMessage·ChatDonationMessage·ChatHide에 `id?: string`을 더한다.

### 에러 케이스

스트림 추가 실패는 id 없이 발행한다. 조회 실패·빈 목록·방송 종료는 RECENT 없이 실시간 전달을 이어간다. 기존 연결 거절과 송신 오류를 유지한다.

### 컴포넌트 Props

ChatPanel의 channelId, live, onClose와 StudioBroadcastPage의 기존 입력을 유지한다. 두 채팅 칸만 recent를 요청한다.

### 제외 범위

#198의 DB 저장·10초 회차·chat:logs·4,000바이트 제한, 다시보기, 부하 측정.

## 범위 확인

이슈의 Redis 키와 웹소켓 메시지 변경에 한정한다. 기존 파일은 ChatService, ChatWebSocketHandler, ChatHandshakeInterceptor, DonationService, BroadcastService, useChat, ChatPanel, StudioBroadcastPage와 관련 테스트다. 테이블·결제·권한 변경은 없다.

## 테스트 시나리오

### 정상

- [x] [정상] `afterConnectionEstablished` — should send the last fifty chats and donations in order when a guest joins after sixty messages
- [x] [정상] `afterConnectionEstablished` — should send all three messages when only three were published
- [x] [정상] `afterConnectionEstablished` — should deliver every live chat once alongside the snapshot when two servers publish during entry
- [x] [정상] `recent` — should fill fifty visible slots from older messages when a hide precedes a new chat by the same member
- [x] [정상] `publishDonation` — should publish without adding to the new broadcast when an earlier donation commits late
- [x] [정상] `ChatPanel` — should show the last fifty mixed messages followed by live chat when a guest opens the channel
- [x] [정상] `StudioBroadcastPage` — should show recent chat and append live chat when the studio opens
- [x] [정상] `useChat` — should fill ten missing messages without duplicates when the socket reconnects
- [x] [정상] `useChat` — should merge by numeric stream id and keep notices beside their preceding chat when live events arrive first
- [x] [정상] `useChat` — should keep only newer messages by a hidden member when a stale snapshot arrives after HIDE
- [x] [정상] `useChat` — should request only live events when the three OBS screens use the default connection

### 경계

- [x] [경계] `afterConnectionEstablished` — should share two reads across two hundred connections when the first read is still running
- [x] [경계] `recent` — should return the newest fifty when the stream has fifty and then fifty one messages
- [x] [경계] `send` — should retain exactly the latest hundred records when the hundredth and hundred first messages arrive
- [x] [경계] `recent` — should keep the newest messages within sixty four KiB when messages approach four KiB
- [x] [경계] `recent` — should keep the full frame at sixty four KiB and drop the oldest at one byte over when text uses UTF-8
- [x] [경계] `openChat` — should remove the old stream and keep the new one when a replacement opens before the old close
- [x] [경계] `closeChat` — should delete the stream and serve no history when a broadcast ends and restarts
- [x] [경계] `afterConnectionEstablished` — should send only live events when the channel is offline or has no messages

### 예외

- [x] [예외] `send` — should deliver chat without an id when the stream rejects writes
- [x] [예외] `afterConnectionEstablished` — should keep receiving live chat without a retry when reading history fails

### 검증 후 추가

- [x] [정상] `useChat` — should request recent chat again and fill ten missing messages without duplicates when the socket reconnects

기존 구현으로 통과. `useChat.test.ts` 12개 통과. 재연결 주소와 실시간으로 먼저 받은 마지막 글의 중복 제거를 확인했다.

## 기존 구현으로 이미 동작하는 시나리오

[정상] `useChat` — should request recent chat again and fill ten missing messages without duplicates when the socket reconnects — `useChat.ts:100,105`에서 같은 주소로 재연결한다.

[정상] `useChat` — should request only live events when the three OBS screens use the default connection — `useChat.ts:51`, `OverlayChatPage.tsx:14`, `OverlayDonationsPage.tsx:19`, `OverlayTtsPage.tsx:11` (기존 OBS 연결)

## 기대값이 바뀌는 기존 테스트

| 테스트 | 지금 기대값 | 새 기대값 | 이유 |
| --- | --- | --- | --- |
| ChatRestrictionIntegrationTest.java:271,1753~1779 | HIDE type·memberId | 같은 두 필드와 스트림의 실제 id | 가리기 순서 비교 |

## 준비 코드만 바뀌는 기존 테스트

ChatWebSocketIntegrationTest.java:490, ChatRestrictionIntegrationTest.java:1851~1856의 발행 장애 주입과 호출 확인을 convertAndSend에서 발행 스크립트 실행으로 옮긴다.

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 비로그인·스튜디오 60개 중 50개와 새 글, 3개 | 테스트 | [정상] `afterConnectionEstablished` — should send the last fifty chats and donations in order when a guest joins after sixty messages<br>[정상] `afterConnectionEstablished` — should send all three messages when only three were published<br>[정상] `ChatPanel` — should show the last fifty mixed messages followed by live chat when a guest opens the channel<br>[정상] `StudioBroadcastPage` — should show recent chat and append live chat when the studio opens<br>[경계] `recent` — should return the newest fifty when the stream has fifty and then fifty one messages |
| 두 서버 입장 중 누락·중복·순서 | 테스트 | [정상] `afterConnectionEstablished` — should deliver every live chat once alongside the snapshot when two servers publish during entry<br>[정상] `useChat` — should merge by numeric stream id and keep notices beside their preceding chat when live events arrive first |
| 재연결 10개 보충 | 테스트 | [정상] `useChat` — should fill ten missing messages without duplicates when the socket reconnects (10은 예시값) |
| 200개 연결과 다음 읽기 | 테스트 | [경계] `afterConnectionEstablished` — should share two reads across two hundred connections when the first read is still running (200은 예시값) |
| 가리기 전후·빈자리·역순 도착 | 테스트 | [정상] `recent` — should fill fifty visible slots from older messages when a hide precedes a new chat by the same member<br>[정상] `useChat` — should keep only newer messages by a hidden member when a stale snapshot arrives after HIDE |
| 종료·재시작·오프라인·교체 | 테스트 | [경계] `openChat` — should remove the old stream and keep the new one when a replacement opens before the old close<br>[경계] `closeChat` — should delete the stream and serve no history when a broadcast ends and restarts<br>[경계] `afterConnectionEstablished` — should send only live events when the channel is offline or has no messages |
| OBS 3화면 재생 방지 | 테스트 | [정상] `useChat` — should request only live events when the three OBS screens use the default connection (요청 없는 연결에 과거 이벤트가 없으므로 재생 입력도 없음) |
| 저장·조회 장애와 연결 유지 | 테스트 | [예외] `send` — should deliver chat without an id when the stream rejects writes<br>[예외] `afterConnectionEstablished` — should keep receiving live chat without a retry when reading history fails |
| 64KB와 100개 | 테스트 | [경계] `send` — should retain exactly the latest hundred records when the hundredth and hundred first messages arrive<br>[경계] `recent` — should keep the newest messages within sixty four KiB when messages approach four KiB<br>[경계] `recent` — should keep the full frame at sixty four KiB and drop the oldest at one byte over when text uses UTF-8 |

**커버리지:** AC 9개 / 시나리오 21개 / 미커버 0개 / 테스트 아닌 확인 0개

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 이전 방송의 늦은 후원이 새 방송에 남는다 | 시나리오 | [정상] `publishDonation` — should publish without adding to the new broadcast when an earlier donation commits late |
| 오류 안내가 재정렬로 다른 글 옆에 붙는다 | 시나리오 | [정상] `useChat` — should merge by numeric stream id and keep notices beside their preceding chat when live events arrive first |
| 끊긴 동안 받은 가리기는 기존 화면에 남을 수 있다 | 범위 밖 | C8의 한계. 새 조회에서 가린 글을 제외한다 |


## Red 기록

- 백엔드 종료 1. 201개 중 신규 15개와 HIDE 기대값 변경 3개 실패. 방송 정리·읽기 시작·HIDE 단언 실패 및 `not implemented` 예외를 확인했다.
- 프런트 종료 1. 92개 중 최근 채팅 주소·누락·순서·가리기 5개 실패. 기존 OBS 연결 1개 통과.
- stub은 ChatService의 recent와 publishDonation 새 시그니처다. 시나리오 21개, 추가 테스트 21개, 불일치 0개.

### 기존 구현으로 통과

- `should request only live events when the three OBS screens use the default connection` — useChat.ts:51

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음

## Green 기록

최근 채팅 시나리오 21개 통과. 관련 백엔드 300개, 프런트 176개 통과. 테스트 변경 검사와 프런트 타입 검사·변경 파일 린트 종료 0. 커버리지 명령은 미설정이다.

### 준비 코드 수정

- ChatWebSocketIntegrationTest.java:258,277,746와 ChatRestrictionIntegrationTest.java:223,272,1856~1861에서 실제 방송 ID를 유지하고 발행 실패 주입·호출 확인을 Redis 스크립트에 맞췄다. HIDE의 id는 해당 방송 스트림에서 읽는다.

### 장치에 기대는 테스트

- `should share two reads across two hundred connections when the first read is still running` — ChatWebSocketHandler.java:87~89의 대기 목록 공유
- `should retain exactly the latest hundred records when the hundredth and hundred first messages arrive` — ChatService.java:60의 MAXLEN 100
- `should remove the old stream and keep the new one when a replacement opens before the old close` — BroadcastService.java:35의 이전 스트림 삭제
- `should delete the stream and serve no history when a broadcast ends and restarts` — BroadcastService.java:46의 종료 스트림 삭제
- `should deliver chat without an id when the stream rejects writes` — ChatService.java:60의 pcall

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — Given 채팅과 후원이 합쳐 60개 오간 방송, When 비로그인으로 채널 페이지를 연다, Then 마지막 50개가 쓴 순서대로 보이고 새 채팅이 그 아래로 이어진다. 스튜디오 방송하기의 채팅 칸도 같다. 3개만 오갔으면 3개가 보인다

✅ 충족

- 테스트: `should send the last fifty chats and donations in order when a guest joins after sixty messages` (ChatWebSocketIntegrationTest.java:432), `should send all three messages when only three were published` (같은 파일:455), `should return the newest fifty when the stream has fifty and then fifty one messages` (같은 파일:524).
- 테스트: `should show the last fifty mixed messages followed by live chat when a guest opens the channel` (ChatPanel.test.tsx:431), `should show recent chat and append live chat when the studio opens` (StudioBroadcastPage.test.tsx:1124).
- 구현: ChannelPage.tsx:55,145, ChatPanel.tsx:32, StudioBroadcastPage.tsx:534, useChat.ts:100,142~144, ChatHandshakeInterceptor.java:49~50, ChatWebSocketHandler.java:76~77,96~101, ChatService.java:317~349.
- 근거: 비로그인 요청으로 실제 핸드셰이크를 거쳐 11~60번과 새 글, 3건 전부를 확인한다. 50건에서는 첫 글을 보존하고 51건에서는 둘째부터 보낸다. 두 화면 모두 최근 채팅을 요청하고 표시된 51개 글의 순서를 비교한다.

### AC 2 — Given 앱 두 대에 나뉘어 붙은 시청자, When 한 명이 들어오는 동안 다른 회원들이 채팅을 계속 보낸다, Then 들어온 화면에는 읽은 것 중 가장 앞선 채팅부터 마지막까지 빠지거나 두 번 보이는 것이 없고 순서가 같다

✅ 충족

- 테스트: `should deliver every live chat once alongside the snapshot when two servers publish during entry` (ChatWebSocketIntegrationTest.java:465), `should merge by numeric stream id and keep notices beside their preceding chat when live events arrive first` (useChat.test.ts:226).
- 구현: ChatWebSocketHandler.java:68~77,93~108,176~190, ChatService.java:60~68,80~84,156, useChat.ts:39~42,64~81,142~144.
- 근거: 서버 두 곳에서 조회 도중 발행한 세 글이 실시간으로 각각 한 번씩 오고 첫 글부터 넷째까지 조회 결과와 일치한다. 실시간 글이 먼저 와도 화면은 중복을 제거하고 같은 시각의 2번을 10번 앞에 둔다. 방 등록을 생략하자 실시간 수신이 끊겼고 정렬을 빼자 화면 순서가 틀렸다.

### AC 3 — Given 채팅이 보이던 화면의 연결이 끊긴 동안 채팅 10개가 오갔다, When 다시 붙는다, Then 그 10개가 제자리에 보이고 이미 보이던 것은 두 번 보이지 않는다

⚠️ 부분 충족

- 테스트: `should fill ten missing messages without duplicates when the socket reconnects` (useChat.test.ts:207~223).
- 구현: ChatPanel.tsx:32, StudioBroadcastPage.tsx:534, useChat.ts:64~81,98~119,142~144. 두 화면에서 만든 주소를 재연결에도 쓰며 기존 두 글과 새 열 글을 합친다.
- 근거: 중복 제거를 빼자 0번과 1번이 두 번 보였다. 다만 테스트는 기본값 `useChat(7)`로 연결해 두 번째 소켓에 RECENT를 직접 넣는다. 재연결 주소에서만 `recent=true`를 제거해도 `node ../../node_modules/vitest/vitest.mjs run useChat.test.ts --reporter=verbose` 결과 11개 모두 통과했다. 세 테스트 파일에서 `rg -n "recent=true|reconnect|reconnected|\.url"`로 확인한 요청 단언은 ChatPanel.test.tsx:435와 StudioBroadcastPage.test.tsx:1129의 첫 연결에만 있다. 재연결 요청 자체를 확인해야 누락을 잡는다.

### AC 4 — Given 연결 200개가 같은 채팅방에 한꺼번에 붙는다, When 최근 채팅을 보낸다, Then 모두 받고, 스트림을 읽은 횟수는 연결 수가 아니라 서버마다 몇 번이다. 읽는 중에 온 연결은 그다음 읽기의 결과를 받는다

✅ 충족

- 테스트: `should share two reads across two hundred connections when the first read is still running` (ChatWebSocketHandlerTest.java:248~285).
- 구현: ChatWebSocketHandler.java:48,81~109, ChatService.java:306~309.
- 근거: 첫 조회를 멈추고 199개를 더 붙인다. 조회 두 번과 각 연결의 수신 내용을 따로 확인한다. 서버마다 방별 대기 목록을 두고 다음 조회로 넘긴다. 대기 목록에 넣는 줄을 빼자 200개 수신 대기에서 실패했다.

### AC 5 — Given 활동을 제한한 회원의 채팅과 후원이 최근 50개 안에 있다, When 새로 들어온다, Then 그 회원이 제한 전에 쓴 것은 빠지고 그보다 앞선 채팅으로 채워진다. 제한이 풀린 뒤에 쓴 것은 보인다. HIDE가 RECENT보다 먼저 와도 가린 글이 되살아나지 않는다

✅ 충족

- 테스트: `should fill fifty visible slots from older messages when a hide precedes a new chat by the same member` (ChatWebSocketIntegrationTest.java:499), `should keep only newer messages by a hidden member when a stale snapshot arrives after HIDE` (useChat.test.ts:241).
- 구현: ChatRestrictionService.java:67, ChatService.java:47~68,321~346,364~367, useChat.ts:73~74,127~144.
- 근거: 이전 49개와 다시 쓴 한 글만 남고 가린 채팅과 후원은 빠진다. HIDE보다 늦게 온 RECENT에서 다른 회원과 새 글만 남는다. 서버 필터와 화면의 가리기 기준을 각각 빼자 해당 테스트가 실패했다.

### AC 6 — Given 방송을 끝내고 같은 채널이 다시 시작했다, When 새로 들어온다, Then 지난 방송의 채팅은 보이지 않는다. 방송 중이 아닌 채널은 비어 있고, 끝난 방송의 스트림은 Redis에 남지 않는다. 앞 방송을 닫기 전에 새 방송이 열려도 같다

✅ 충족

- 테스트: `should remove the old stream and keep the new one when a replacement opens before the old close` (BroadcastIntegrationTest.java:297), `should delete the stream and serve no history when a broadcast ends and restarts` (같은 파일:316), `should leave the next broadcast live with its own chat participants when an overlapping old end finishes late` (같은 파일:620).
- 테스트: `should send only live events when the channel is offline or has no messages` (ChatWebSocketIntegrationTest.java:581), `should publish without adding to the new broadcast when an earlier donation commits late` (같은 파일:512).
- 구현: BroadcastService.java:30~49,190~206,231~248, ChatService.java:72~83,306~309,348,352~357, DonationService.java:90.
- 근거: 실제 Redis에서 종료 및 교체 직후 이전 키가 사라지고 중복 시작에도 새 키가 남는다. 늦은 종료에도 새 방송 ID를 유지한다. 조회는 현재 ID로만 읽고 오프라인이면 이전 키가 있어도 비운다. 두 삭제를 따로 빼자 각 이전 키 검사에서 실패했다.

### AC 7 — Given OBS 채팅창, 후원 알림, TTS 화면, When 방송 중에 새로 고친다, Then 지난 채팅과 후원 알림이 다시 나오지 않고 소리도 나지 않는다

✅ 충족

- 테스트: `should request only live events when the three OBS screens use the default connection` (useChat.test.ts:256~259).
- 구현: OverlayChatPage.tsx:14~17, OverlayDonationsPage.tsx:19~44, OverlayTtsPage.tsx:11~31,60, useChat.ts:84,92,100, ChatHandshakeInterceptor.java:49~50, ChatWebSocketHandler.java:76~77.
- 근거: 화면 세 곳 모두 기본 연결을 쓴다. 테스트가 확인한 주소에는 최근 채팅 요청이 없다. 새로 열 때 목록은 비고 서버가 과거 글을 보내지 않아 이전 알림과 음성의 입력이 없다.

### AC 8 — Given 스트림에 남기거나 읽는 것이 실패한다, When 회원이 채팅을 보내고 다른 사람이 들어온다, Then 채팅은 그대로 전달되고 들어온 화면은 최근 채팅 없이 시작한다. 연결은 끊기지 않는다

✅ 충족

- 테스트: `should deliver chat without an id when the stream rejects writes` (ChatWebSocketIntegrationTest.java:594), `should keep receiving live chat without a retry when reading history fails` (같은 파일:609).
- 구현: ChatService.java:60~68,156~157,306~314, ChatWebSocketHandler.java:96~108,176~190.
- 근거: 잘못된 자료형의 키에 저장할 때도 실시간 글이 도착하고 최근 조회는 비어 있다. 조회 오류를 주입한 연결에서 재시도나 종료 없이 새 글을 받는다. `pcall`을 `call`로 바꾸자 전송 성공 단언이 실패했다.

### AC 9 — Given 최근 채팅이 모두 4KB에 가까운 메시지다, When 새로 들어온다, Then 받는 것은 64KB를 넘지 않고 최신 것부터 남으며 연결이 끊기지 않는다. 채팅이 100개를 넘어도 스트림에는 100개만 남는다

✅ 충족

- 테스트: `should retain exactly the latest hundred records when the hundredth and hundred first messages arrive` (ChatWebSocketIntegrationTest.java:533), `should keep the newest messages within sixty four KiB when messages approach four KiB` (같은 파일:546), `should keep the full frame at sixty four KiB and drop the oldest at one byte over when text uses UTF-8` (같은 파일:560).
- 구현: ChatService.java:38~41,60,320~349, ChatWebSocketHandler.java:97~101,247~255.
- 근거: 한글 메시지 50개 중 35~50번을 받고 연결을 유지해 새 글도 받는다. 전체 UTF-8 크기 65,536바이트에서는 17개, 1바이트 초과에서는 16개다. 100번째와 101번째에 각각 100건을 확인하고 첫 글과 끝 글을 대조한다. MAXLEN을 빼자 101번째에 실패했다.

### 요약

AC 9개 중 — ✅ 8 / ⚠️ 1 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [정상] `useChat` — should request recent chat again and fill ten missing messages without duplicates when the socket reconnects

`useChat(7, true)`로 시작하고 두 번째 소켓의 주소에 `recent=true`가 있는지 확인한 뒤 기존 2개와 새 10개의 순서를 비교한다.

### 가짜 테스트 목록

없음. AC 3의 단언은 병합 오류를 잡고 재연결 주소 누락은 잡지 못한다.

### 변이 검사

Green 2878657의 임시 복사본에만 적용했다. 아래 예상은 실행 전에 정한 실패 대상이다. 각 묶음 뒤 복사본의 원본 바이트를 복구했다.

- 1묶음 — 대기 목록 추가, 가린 회원 제외, 교체 시 이전 스트림 삭제, MAXLEN 100을 제거했다. 예상 `batchesConnections`, `hidesOnlyEarlierEntries`, `replacesStream`, `trimsStream`. 97개 중 이 4개만 실패했다.
- 2묶음 — 종료 시 스트림 삭제를 빼고 `pcall`을 `call`로 바꿨다. 예상 `closesStream`, `writeFailure`. 89개 중 이 2개만 실패했다.
- 3묶음 — 최근 채팅을 요청한 연결의 방 등록을 생략했다. 예상 `mixedHistory`, `joinsDuringPublishing`, `lateDonation`, `trimsByBytes`, `emptyAndOffline`, `readFailure`. 49개 중 이 6개만 실패했다.
- 4묶음 — 번호 순서 삽입을 빼고 끝에 붙였다. 예상 `should merge by numeric stream id…`. 실제 11개 중 예상한 테스트와 `should keep only newer messages…`가 실패했다. 단독 변이에서 다른 회원의 글도 뒤로 밀렸다.
- 5묶음 — 중복 번호 제외를 뺐다. 예상 `should fill ten missing messages…`, `should merge by numeric stream id…`, `should keep only newer messages…`. 11개 중 이 3개만 실패했다.
- 6묶음 — 가리기 기준 비교와 재연결 주소의 `recent=true`를 뺐다. 예상 `should keep only newer messages…`, `should fill ten missing messages…`. 11개 중 가리기만 실패했다. 하나씩 다시 돌려 가리기는 1개 실패, 재연결 주소는 11개 모두 통과했다.
- 복구 후 네 파일 모두 Green의 Git 해시와 일치했다. `git diff --stat`은 비어 있었고 같은 테스트를 다시 실행해 백엔드 97개와 프런트 11개가 통과했다.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 검증 절차 확인
2. `rg -n "^## |^### " docs/result/scenarios/issue-197.md` → 시나리오 절 위치와 기존 검증 절 부재 확인
3. `rg -n "^## |^### |②" C:\tdd-harness\skills\test-scenarios\SKILL.md` → 경계 규칙 190행 확인
4. `git status --short --branch` → 대상 브랜치와 깨끗한 상태 확인
5. `git diff --name-only main...HEAD` → 변경 파일 16개
6. `Get-Date -Format yyyy-MM-dd` → 기록 날짜 확인
7. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-197.md | Select-Object -Skip 38` → 시나리오 21개와 AC 9개, 장치 5개 확인
8. `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java (1~끝)` → 구독과 대기 목록 확인
9. `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatService.java (1~끝)` → 발행, 조회, 용량 제한 확인
10. `rg -n "should (send the last|send all three|deliver every live|fill fifty|publish without adding|share two|return the newest|retain exactly|keep the newest|keep the full|remove the old|delete the stream|send only live|deliver chat without|keep receiving live)|should (show the last|show recent|fill ten|merge by numeric|keep only newer|request only live)" backend/src/test frontend/src` → 시나리오 21개 이름 확인
11. `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/broadcast/BroadcastService.java (20~75행)` → 교체와 종료 스크립트 확인
12. `Get-Content -Encoding UTF8 frontend/src/components/useChat.ts (1~끝)` → 연결 및 병합 경로 확인
13. `Get-Content -Encoding UTF8 frontend/src/components/useChat.test.ts (190~275행)` → 재연결과 정렬, 가리기, OBS 단언 확인
14. `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/chat/ChatWebSocketHandlerTest.java (246~288행)` → 대기 중 200개 연결 검증 확인
15. `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/broadcast/BroadcastIntegrationTest.java (295~345행)` → 종료 및 교체 단언 확인
16. `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java (428~675행)` → 조회와 장애, 용량 단언 확인
17. `rg -n "C8|최근 채팅|64KB|200개|가리기" docs/result/prd/chat.md` → C6과 C8 절 확인
18. `git rev-parse --short HEAD` → 2878657 확인
19. `rg -n "useChat\(|recent|ChatPanel|publishDonation|publishHide|START_CHAT|END_CHAT|onUnavailable|closeChat|openChat" frontend/src/pages/*Overlay* frontend/src/components/ChatPanel.tsx frontend/src/pages/StudioBroadcastPage.tsx frontend/src/pages/ChannelPage.tsx backend/src/main/java/com/livestream -g "*.java" -g "*.tsx"` → 화면과 서버 연결 지점 확인, Overlay 와일드카드 오류는 아래에서 재검색
20. `Get-ChildItem -Name backend,frontend` → 테스트 실행 파일과 의존성 확인
21. `Get-Content -Encoding UTF8 frontend/src/components/ChatPanel.test.tsx (431~465행)` → 비로그인 화면 단언 확인
22. `Get-Content -Encoding UTF8 frontend/src/pages/StudioBroadcastPage.test.tsx (1124~1155행)` → 스튜디오 단언 확인
23. `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java (385~429행)` → 조회 요청과 채팅 전송 도우미 확인
24. `Get-Command python,bash,java,node` → node와 bash 확인, java는 PATH에 없음
25. `rg -n "chatOpen|setChatOpen" frontend/src/pages/ChannelPage.tsx` → 채팅 기본 열림 확인
26. `rg -n "useChat\(|messages|speak\(" frontend/src/pages -g "Overlay*Page.tsx"` → OBS 세 화면의 기본 연결 확인
27. `rg -n "recent|useChat|reconnect|url" frontend/src/components/useChat.test.ts` → 기본값과 재연결 호출 확인
28. `rg -n "test|[Pp]rojectDir|rootDir|\.\./" backend/build.gradle.kts backend/settings.gradle.kts` → Gradle 테스트 입력 확인
29. `Get-Command git,tar,cmd` → git과 tar 확인
30. `Get-Content -Encoding UTF8 docs/result/prd/chat.md (211~226행)` → C8 동작과 200개 보관 규칙 확인
31. `Get-Item "$HOME/.jdks/liberica-21.0.7/bin/java.exe"` → JDK 21 확인
32. `Get-ChildItem -Name backend/build/test-results/test -Filter "*ChatWebSocket*"` → 기존 결과 파일 확인
33. `rg -n "recent|chat:log:|chat:live:|publish|XADD|wrong type|should .*\b(id|stream)\b" backend/src/test/java/com/livestream/{chat,broadcast} -g "*WebSocket*Test.java" -g "BroadcastIntegrationTest.java"` → PowerShell 중괄호 구문 오류, 경로 수정해 재검색
34. `rg -n "reuse|[Rr]eusable|Testcontainers|Oracle" docs/dev-setup.md` → Oracle 재사용 설정 확인
35. `git ls-files backend/gradle/wrapper infra/nginx/nginx.conf` → Gradle 래퍼와 nginx 입력 확인
36. `rg -n "chat:log:|chat:live:|recent\(" backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java backend/src/test/java/com/livestream/broadcast/BroadcastIntegrationTest.java` → 방송 키 관련 단언 확인
37. `Get-Content -Raw -Encoding UTF8 frontend/vite.config.ts` → Vitest 환경 확인
38. `Get-ChildItem -Name Env: | Select-String "JAVA_HOME|DOCKER|GRADLE"` → 실행 환경 변수 이름 확인
39. `rg -n "should |\.receive\(" frontend/src/components/useChat.test.ts` → 화면 변이의 영향 범위 확인
40. `rg -n "test|docker|TEST|include" backend/build.gradle.kts` → 테스트 실행 설정 확인
41. `rg -n "should |\.receive\(" frontend/src/components/ChatPanel.test.tsx | Select-String "hide|recent|HIDE|글|id|socket"` → 채팅 패널의 수신 사례 확인
42. `rg -n "recent|chat:log:|chat:live:|publish|XADD|wrong type|should .*\b(id|stream)\b" backend/src/test/java/com/livestream/chat backend/src/test/java/com/livestream/broadcast -g "*WebSocket*Test.java" -g "BroadcastIntegrationTest.java" | Select-String "recent|chat:log:|wrong type|XADD"` → 경로 수정 후 관련 테스트 확인
43. `rg -n "chat|\.send\(" frontend/src/pages/StudioBroadcastPage.test.tsx | Select-String "chat|Chat|\.send\("` → 스튜디오 수신 사례 확인
44. `docker ps --format "{{.Image}} {{.Status}}"` → 테스트 Oracle 실행 중
45. `New-Item -ItemType Directory, git archive 2878657 backend infra/nginx frontend, tar -xf, Get-ChildItem -Name` → Green의 임시 복사본 준비
46. `rg -n "class (ChatWebSocketIntegrationTest|ChatWebSocketHandlerTest|BroadcastIntegrationTest)|@DisplayName\(\"should .*\b(chat|donation|stream)\b" backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java backend/src/test/java/com/livestream/broadcast/BroadcastIntegrationTest.java` → 관련 클래스와 테스트 이름 확인
47. `rg -n "ChatWebSocketIntegrationTest|@Testcontainers|@SpringBootTest|beforeAll|@BeforeAll|@AfterAll" backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java` → 통합 테스트 실행 범위 확인
48. `Get-ChildItem -Name frontend/.ac197-f7f0198b/frontend` → 프런트 복사본 확인
49. `rg -n "recent|id|Chat" frontend/src/pages/StudioBroadcastPage.test.tsx | Select-String "class ChatSocket|id:|recent"` → 스튜디오 소켓 사용 확인
50. 임시 복사본 ChatWebSocketHandler·ChatService·BroadcastService·ChatService `.\gradlew.bat test --tests "ChatWebSocketHandlerTest*" --tests "ChatWebSocketIntegrationTest*" --tests "BroadcastIntegrationTest*" --console=plain` → 97 tests completed, 4 failed
51. 임시 복사본 BroadcastService·ChatService `.\gradlew.bat test --tests "BroadcastIntegrationTest*" --tests "ChatWebSocketIntegrationTest*" --console=plain` → 89 tests completed, 2 failed
52. 임시 복사본 ChatWebSocketHandler `.\gradlew.bat test --tests "ChatWebSocketIntegrationTest*" --console=plain` → 49 tests completed, 6 failed
53. 임시 복사본 useChat `node ../../node_modules/vitest/vitest.mjs run useChat.test.ts --reporter=verbose` → Tests 2 ⎯⎯⎯⎯⎯⎯⎯
54. 임시 복사본 useChat `node ../../node_modules/vitest/vitest.mjs run useChat.test.ts --reporter=verbose` → Tests 3 ⎯⎯⎯⎯⎯⎯⎯
55. 임시 복사본 useChat·useChat `node ../../node_modules/vitest/vitest.mjs run useChat.test.ts --reporter=verbose` → Tests 1 ⎯⎯⎯⎯⎯⎯⎯
56. 임시 복사본 useChat `node ../../node_modules/vitest/vitest.mjs run useChat.test.ts --reporter=verbose` → Tests 1 ⎯⎯⎯⎯⎯⎯⎯
57. 임시 복사본 useChat `node ../../node_modules/vitest/vitest.mjs run useChat.test.ts --reporter=verbose` → Tests  11 passed (11)
58. `git diff --stat` → 작업 트리 차이 없음
59. `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/broadcast/BroadcastIntegrationTest.java (603~659행)` → 오래된 방송 표시 정리 확인
60. `Get-Content -Encoding UTF8 backend/src/test/java/com/livestream/broadcast/BroadcastIntegrationTest.java (487~547행)` → 늦은 종료 단언 확인
61. `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/broadcast/BroadcastService.java (182~250행)` → 종료 시 방송 ID 비교 확인
62. `Resolve-Path, git rev-parse 2878657:<파일>, git hash-object --no-filters <복사본>` → 네 파일 해시 일치
63. 임시 복사본 복구본 `.\gradlew.bat test --tests "ChatWebSocketIntegrationTest*" --tests "ChatWebSocketHandlerTest*" --tests "BroadcastIntegrationTest*" --console=plain` → BUILD SUCCESSFUL
64. 임시 복사본 복구본 `node ../../node_modules/vitest/vitest.mjs run useChat.test.ts --reporter=verbose` → Tests  11 passed (11)
65. `rg -n "recent|chat:log" backend/src/main/java/com/livestream/chat/ChatHandshakeInterceptor.java backend/src/main/java/com/livestream/broadcast/BroadcastService.java` → 요청 플래그와 삭제 위치 확인
66. `rg -n "recent=true|reconnect|reconnected|\.url" frontend/src/components/ChatPanel.test.tsx frontend/src/pages/StudioBroadcastPage.test.tsx frontend/src/components/useChat.test.ts` → 재연결 주소 단언 누락 확인
67. `git status --short --branch` → 임시 복사본만 추가된 상태 확인
68. `Get-ChildItem frontend/.ac197-f7f0198b/backend/build/test-results/test -Filter 'TEST-*.xml' | ForEach-Object { ([xml](Get-Content -Raw -Encoding UTF8 $_.FullName)).testsuite.tests } | Measure-Object -Sum` → 백엔드 97개 집계
69. `Resolve-Path, Remove-Item -LiteralPath <임시 복사본> -Recurse -Force, Test-Path` → 임시 복사본 삭제 확인
70. `git status --short --branch` → 대상 브랜치와 깨끗한 상태 확인
71. `git diff --stat` → 차이 없음


---

## AC 검증 (재검증 2026-12-29)

> `harness:ac-verifier` 출력 원문 (2026-12-29, 로컬 시각 기준). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 3 — Given 채팅이 보이던 화면의 연결이 끊긴 동안 채팅 10개가 오갔다, When 다시 붙는다, Then 그 10개가 제자리에 보이고 이미 보이던 것은 두 번 보이지 않는다

✅ 충족

- 테스트: `should request recent chat again and fill ten missing messages without duplicates when the socket reconnects` (frontend/src/components/useChat.test.ts:226~243). 첫 연결에서 0, 1을 받은 뒤 끊고 1초 뒤 두 번째 소켓의 주소를 검사한다. 실시간으로 11을 먼저 받고 0~11을 다시 받아도 화면에 넘기는 목록이 0~11 순서로 한 번씩만 들어 있는지 확인한다.
- 구현: ChatPanel.tsx:32와 StudioBroadcastPage.tsx:534가 `useChat(channelId, true)`를 호출한다. useChat.ts:100~106,119는 재연결 때도 같은 주소를 사용한다. ChatHandshakeInterceptor.java:49~50과 ChatWebSocketHandler.java:76~77,96~101에서 요청을 받아 최근 채팅을 보낸다. useChat.ts:64~81,142~144에서 기존 목록을 유지하며 같은 ID를 건너뛰고 숫자 순서로 삽입한다.
- 근거: 첫 검증에서 빠졌던 재연결 주소 단언이 237행에 추가됐다. 재연결에서만 `recent=true`를 빼면 이 단언에서 실제 주소 `ws://localhost:3000/ws/chat?channelId=7`로 실패했다. 10개는 대조표의 예시값이다.

### 요약

AC 1개 중 — ✅ 1 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

없음.

### 실행한 명령 목록

1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\ac-verifier.md` → 검증 절차 확인
2. `rg -n '^## |재연결|다시 붙|AC 3' docs/result/scenarios/issue-197.md` → 대조표, 예시값, 첫 검증의 주소 단언 누락 확인
3. `rg -n '②|^## 6' C:/tdd-harness/skills/test-scenarios/SKILL.md` → 예시값은 경계 검사에서 제외
4. `rg --files frontend/src | rg 'useChat|ChatPanel|StudioBroadcastPage'` → 훅과 화면 파일 확인
5. `git log -1 --oneline` → cfa2c5a
6. `git status --short --branch` → feat/chat/issue-197, 변경 없음
7. `Get-Date -Format yyyy-MM-dd` → 2026-12-29
8. `Get-Content -Encoding UTF8 frontend/src/components/useChat.ts` → 주소 재사용과 ID 병합 확인
9. `Get-Content -Encoding UTF8 frontend/src/components/useChat.test.ts` → 두 번째 소켓 주소와 메시지 순서 단언 확인
10. `rg -n 'useChat\(' frontend/src/components/ChatPanel.tsx frontend/src/pages/StudioBroadcastPage.tsx` → 두 화면 모두 true
11. `rg -n 'recent|RECENT' backend/src/main -g '*Chat*java'` → 연결 요청부터 최근 목록 전송까지 확인
12. `rg -n 'recent|useChat' frontend/src/pages -g '*Overlay*.tsx'` → 기본값 사용 지점 확인
13. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-197.md | Select-Object -Index (174..180)` → 첫 판정의 근거 확인
14. `rg -n 'should request recent|next.url|next.receive|0.*,.*11' frontend/src/components/useChat.test.ts` → 변이 시 실패할 테스트는 226행의 `should request recent chat again and fill ten missing messages without duplicates when the socket reconnects` 하나로 지정
15. `rg -n 'const socket = new WebSocket|recent=true|setTimeout|mergeMessages|ids.has|findIndex|setMessages\(current => merge' frontend/src/components/useChat.ts` → 변이 지점 106행 확인
16. `rg --files -g 'vite.config.*' -g 'vitest.config.*' -g 'package.json' | rg '^(frontend/|[^/]+$)'` → 프론트 설정 위치 확인
17. `Get-Content -Encoding UTF8 frontend/vite.config.ts` → jsdom 설정 확인
18. `node -v` → v22.17.0
19. `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatService.java | Select-Object -Index (79..90)` → 현재 방송의 스트림 조회 확인
20. `Get-Content -Encoding UTF8 backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java | Select-Object -Index (70..105)` → 구독 뒤 최근 채팅 요청과 전송 확인
21. `frontend`에서 `node --input-type=module`에 Vitest `startVitest` 스크립트를 전달해 `useChat.test.ts`만 실행 → Vite 변환으로 106행을 메모리에서 `new WebSocket(retryTimer === undefined ? url : url.replace('&recent=true', ''))`로 바꿨다. 예상한 테스트만 237행에서 실패, 나머지 11개 통과. 프로세스 종료로 변이 해제
22. `git diff -- frontend/src/components/useChat.ts` → 출력 없음
23. `frontend`에서 `node ../node_modules/vitest/vitest.mjs run useChat.test.ts --reporter=verbose` → 상위 폴더에서 모듈을 찾지 못해 경로 수정
24. `frontend`에서 `node ./node_modules/vitest/vitest.mjs run useChat.test.ts --reporter=verbose` → 원본 12개 모두 통과

나머지 AC는 첫 검증 판정을 유지한다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-29). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조

- ✅ 방송별 Redis 스트림 `chat:log:{방송ID}`와 마지막 100건 보관 및 교체·종료 시 삭제 — ChatService.java, BroadcastService.java
- ✅ `GET /ws/chat?recent=true`와 `RECENT`, `CHAT`·`DONATION`·`HIDE`의 선택 `id` — ChatHandshakeInterceptor.java, ChatWebSocketHandler.java, ChatService.java
- ✅ 채팅 전송·후원·가리기 발행, 최근 채팅 조회 및 방별 조회 묶기 — ChatService.java, ChatWebSocketHandler.java
- ✅ 후원 커밋 뒤 방송 ID 전달 — DonationService.java
- ✅ 채널·스튜디오의 최근 채팅 요청과 화면 병합 — useChat.ts, ChatPanel.tsx, StudioBroadcastPage.tsx
- ✅ 방송 교체·종료와 방별 묶음 조회 테스트 추가 — BroadcastIntegrationTest.java, ChatWebSocketHandlerTest.java
- ✅ 방송 ID를 유지하는 준비 코드와 후원 발행 장애 주입 변경. 기존 단언 및 테스트 이름 유지 — ChatWebSocketIntegrationTest.java:258,277,746
- ✅ 방송 ID를 유지하는 준비 코드와 가리기 발행 장애 주입 변경. 기존 업무 결과 단언과 테스트 이름 유지 — ChatRestrictionIntegrationTest.java:223,1856
- ✅ 승인한 HIDE JSON 기대값 확장. 스트림 마지막 항목의 실제 ID를 읽어 기존 type·memberId와 함께 대조 — ChatRestrictionIntegrationTest.java:272~277
- ❌ 기존 테스트 기대값: ChatRestrictionIntegrationTest.java:1861
- ✅ RECENT를 받을 수 있도록 가짜 소켓의 입력 타입과 주소 접근 범위 변경, 시나리오 추가 — ChatPanel.test.tsx, useChat.test.ts, StudioBroadcastPage.test.tsx

`ChatRestrictionIntegrationTest.java:1861`의 기존 호출 단언은 `verify(redis).convertAndSend(eq("chat:" + channelId), anyString())`였다. 새 단언은 `verify(redis).execute(any(RedisScript.class), eq(List.of("chat:live:" + channelId)), any(Object[].class))`이다. 발행 대상 채널을 검사하던 단언이 스크립트 입력 키만 검사한다. 같은 키를 읽고 다른 채널에 발행해도 통과할 수 있다. 승인된 HIDE JSON 변경과 별개로, 준비 코드 수정 기준에 따라 범위 재분류가 필요하다. 스크립트 인자에서 기존 발행 대상 `chat:{채널ID}`까지 확인하는 방안을 권한다.

### 운영 코드 검토 근거

- `ChatService.java:45~83,91~92,149~157,352~375`에서 방송 확인과 기록·발행을 한 스크립트로 처리한다. XADD 실패 시에도 발행한다. `DonationService.java:70~90`에서 확정한 방송 ID가 현재 방송과 다르면 실시간 발행만 한다.
- `BroadcastService.java:30~49`에서 같은 방송 재등록과 늦은 종료를 구분한다. 교체 시 이전 스트림을 지우고, 종료 시 현재 방송 ID가 맞을 때만 키를 지운다.
- `ChatWebSocketHandler.java:68~109`에서 입장 후 조회를 의뢰한다. 방별 대기 목록 교체와 추가는 같은 키의 compute에서 직렬화한다. 조회 실패 시에도 `ChatService.java:306~315`가 빈 결과를 돌려 다음 묶음으로 진행한다.
- `ChatService.java:317~349`는 최신 항목부터 읽어 HIDE 이전 글을 제외하고 UTF-8 바이트에 구분자와 JSON 외곽을 포함한다. `useChat.ts:39~81,127~144`는 두 숫자로 ID를 비교하고, 가리기 기준보다 앞선 글을 버리며, 번호 없는 안내를 직전 글 뒤에 둔다.

- **요약** — `🔴 0 / 🟡 0 / ⚪ 0 · 범위 ❌ 1`
- **판단하지 않은 것**
  - AC별 충족 여부와 새 테스트의 검증력은 AC 검증 담당 범위다. 기존 테스트는 변경된 단언과 준비 코드만 대조했다.
  - 연결이 끊긴 동안 놓친 가리기와 HIDE 기록 실패 시 남는 글은 C8에 명시된 한계다.
  - 비밀값·의존성 취약점·로그 개인정보는 보안 점검 범위다. 테스트와 빌드는 재실행하지 않았다.
- **실행한 명령 목록**
  1. `Get-Content -Raw -Encoding UTF8 C:\tdd-harness\agents\code-reviewer.md` → 운영 코드 리뷰와 기록 기준 확인.
  2. `git diff main...HEAD --stat`, `git branch --show-current` → 변경 16파일, feat/chat/issue-197 확인.
  3. `rg -n "^## "`로 시나리오·chat PRD·conventions 각 파일의 절 검색, `rg -n "준비 코드만 고칠 때" C:/tdd-harness/skills/tdd-green/SKILL.md`, `Get-Date -Format yyyy-MM-dd` → 검토 범위와 현지 날짜 확인.
  4. `Get-Content -Encoding UTF8 docs/result/scenarios/issue-197.md | Select-Object -Skip 0 -First 117`, `rg -n "^### " docs/result/prd/chat.md` → 시그니처, 승인된 기대값과 위험, ADR 위치 확인.
  5. `git diff --diff-filter=M main...HEAD -U0 -- "*Test.java" "*.test.ts*" | Where-Object {$_ -match "^(diff |@@|-)" }` → 기존 테스트의 삭제·교체 줄 확인.
  6. `Get-Content -Encoding UTF8 docs/result/prd/chat.md | Select-Object -Skip 161 -First 30` → C6 확인. 5번 diff에서 `Where-Object`, `Select-Object -First 15`, `Select-String`으로 추가 줄을 확인해 발행 장애 주입과 가짜 소켓 변경을 대조했다.
  7. `Get-Content -Encoding UTF8`과 `Select-Object -Skip … -First …`로 chat PRD 211~236행, conventions 5~98행, tdd-green SKILL.md 114~131행을 각각 읽어 C8·계층·준비 코드 기준 확인.
  8. `Get-Content -Encoding UTF8`과 `ForEach-Object`로 ChatService.java 줄 번호 확인. `git diff main...HEAD -U5 -- "*ChatRestrictionIntegrationTest.java" | Select-Object -First 60`, `git diff main...HEAD -U4 -- "*ChatWebSocketIntegrationTest.java" | Select-String "^@@ -257|^@@ -25|^@@ -27|^@@ -48|^@@ -49" -Context 0,10` → 기존 단언 변경 한 곳 확인.
  9. `Get-Content -Encoding UTF8`과 `ForEach-Object`로 ChatWebSocketHandler.java, useChat.ts 확인. `rg -n`으로 DonationService.java의 후원 발행, BroadcastService.java의 방송 키 확인. `git diff main...HEAD -- "*ChatHandshakeInterceptor.java" "*ChatPanel.tsx" "*StudioBroadcastPage.tsx" "*BroadcastService.java" "*DonationService.java"` → 요청·교체·커밋 후 호출 확인.
  10. `Get-Content -Encoding UTF8`으로 chat PRD 34~78행과 ChatHandshakeInterceptor.java 확인. `rg -n`으로 backend/src/main의 발행·구독 호출, 채널·스튜디오의 채팅 표시와 시나리오 준비 코드 기록 검색. `git diff main...HEAD -- frontend/src/components/useChat.ts` → 기존 처리와 비교. `frontend/src/pages/Overlay*` 경로 검색은 Windows에서 실패해 다음 검색에서 글롭을 수정했다.
  11. `Get-Content -Encoding UTF8`으로 chat PRD 142~161행, ChatRedisConfig.java, BroadcastService.java 25~53행, DonationService.java 54~95행 확인. `rg -n`에 `-g "Overlay*.tsx"`와 `-g "ChannelPage.tsx"`를 사용해 OBS 3개 화면의 기본 호출을 확인했다. `frontend/src/App.tsx`는 경로 오류로 라우터를 별도 검색했다.
  12. `Get-Content -Encoding UTF8`으로 OverlayTtsPage.tsx와 OverlayDonationsPage.tsx 각 1~72행 확인. `rg -n`으로 frontend/src의 대기열·라우터와 시나리오의 기존 AC 근거 검색 → OBS 메시지 소비 경로 확인.
  13. `rg -n`으로 DonationService.java의 금액, 회원·후원 마이그레이션과 두 통합 테스트의 방송 준비·HIDE 호출 검색 → 방송별 ID와 기대값 확인. 마지막 검색의 따옴표 오류는 다음 검색에서 수정했다.
  14. `rg -n`으로 donation PRD, 충전·포인트 코드, ChatWebSocketIntegrationTest.java의 방송 준비와 시나리오 130~149행의 기록 확인. `docs/result/prd/point*.md`는 경로 오류였고 PointService.java에서 보유 상한을 확인했다.
  15. `Get-Content -Encoding UTF8`으로 ChatWebSocketIntegrationTest.java 628~641행과 ChatRestrictionIntegrationTest.java 173~204행 확인. `rg -n`으로 backend/src/main의 채팅 키와 compose.yml의 메모리 설정 검색 → 테스트의 방송 시작 경로와 운영 키 확인.
  16. `rg -n`으로 chat PRD의 관련 표현 검색. `git diff main...HEAD --stat -- "backend/src/main" "frontend/src" "perf"`, `git diff main...HEAD -U0 -- "*ChatRestrictionIntegrationTest.java" "*ChatWebSocketIntegrationTest.java"`에서 단언 줄 대조. `git status --short -- docs/result/scenarios/issue-197.md`, `Get-Content -Encoding UTF8 docs/result/scenarios/issue-197.md -Tail 4` → 기존 재검증 기록 뒤에 추가할 위치 확인.

### 범위 판단

가리기 발행 실패 테스트에서 기존 확인을 복원했다. 조회 키와 발행 채널 `chat:{채널ID}`를 함께 확인하며 ChatRestrictionIntegrationTest 104개가 통과했다.

## 리팩터

생략 — 리뷰 🟡 0

## 보안 점검

- 즉시 수정 필요 0건, 권장 수정 0건. 백엔드 컴파일·프런트 타입 검사, npm audit과 Trivy 모두 종료 0. Gradle 잠금 파일은 기존 예외 적용 후 0건이다.
- ⚪ backend/.trivyignore.yaml의 기존 14건은 테스트 전용 의존성 또는 운영 코드에서 쓰지 않는 경로다. 2027-03-10에 재검토하며 해당 경로 도입 시 먼저 재판정한다.
- ⚪ perf의 콘솔 출력은 측정용 집계와 진단이다. 운영 코드의 비밀값·공개 접두사와 커밋된 환경 파일은 검색 결과가 없다.
- ChatService.java:312,359,369는 채널 번호와 예외 종류만 기록한다. ChatHandshakeInterceptor.java:34~50,70~85에서 출처와 채널을 확인하고 recent=true만 허용한다. 인증·쿠키 설정은 변경하지 않았다. application.yml:47~48의 HttpOnly와 SameSite=Lax를 확인했다.
- 전체 검증 1회. 백엔드 빌드와 테스트 1,843개, 프런트 린트와 빌드, perf-guard lint 통과. 프런트 817개 중 816개 통과.
- StudioVideosPage.test.tsx:74는 9,999ms에 저장 중을 기대했지만 비공개가 표시됐다. 이번 변경과 무관한 동영상 화면의 시간 경계 테스트다. 해당 파일만 재실행해 11개 모두 통과했다. 전체 실행은 종료 1이므로 코드 지문은 기록하지 않는다.
