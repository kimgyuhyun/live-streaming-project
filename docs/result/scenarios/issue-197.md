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

## 기존 구현으로 이미 동작하는 시나리오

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
