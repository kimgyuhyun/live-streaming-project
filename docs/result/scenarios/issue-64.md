# 이슈 #64 — 방송 중일 때만 채팅을 쓸 수 있다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/64
> PRD: `docs/result/prd/chat.md`
> 담당: Codex issue-worker
> 상태: 시나리오 승인 (자율 모드)

---

## 시그니처

### 관련 ADR

PRD 채팅 C3에 따라 방송 상태 키 `chat:live:{채널ID}`로 전송 전에 방송 상태를 확인한다. `BroadcastService`는 시작 훅과 대조에서 키를 맞추고 종료 훅에서 지운다. 거부는 WebSocket 연결을 닫지 않고 `ERROR`로 보낸다. 확정 사양 6절에 따라 화면에는 거부 안내를 본인에게만 표시한다.

### 타입

```java
// com.livestream.broadcast.BroadcastService
void onAvailable(String path);
void onUnavailable(String path);
void reconcile();
```

```java
// com.livestream.chat.ChatWebSocketHandler
void handleTextMessage(WebSocketSession session, TextMessage message);
// 로그인·메시지 검증 후 방송 키가 없으면 해당 연결에만
// ERROR(BROADCAST_ENDED, "방송이 종료되었습니다")를 보내고 연결은 유지한다.
```

### 에러 케이스

| 상황 | 에러 코드 | 전달 |
| ---- | --------- | ---- |
| 로그인 회원이 방송 중이 아닌 채널에 보냄 | `BROADCAST_ENDED` | 송신 연결만 |

### 이 이슈에서 만들지 않는 것

로그인 만료, 도배 제한 및 메시지 저장은 이슈 범위가 아니다.

---

## 테스트 시나리오

### 정상

- [ ] [정상] `BroadcastService.onAvailable` — should set the live chat key when the broadcast starts
- [ ] [정상] `BroadcastService.onAvailable` — should restore the live chat key when the broadcast is already running
- [ ] [정상] `BroadcastService.reconcile` — should set the live chat key when a live broadcast exists in the database

### 경계

- [ ] [경계] `ChatWebSocketHandler.handleTextMessage` — should keep the connection open when a send is rejected after the end hook
- [ ] [경계] `ChatWebSocketHandler.handleTextMessage` — should publish on the same connection after the start hook follows an end hook
- [ ] [경계] `BroadcastService.reconcile` — should remove the live chat key when no live broadcast exists in the database
- [ ] [경계] `BroadcastService.onUnavailable` — should remove the live chat key when the unavailable hook ends the broadcast

### 예외

- [ ] [예외] `ChatWebSocketHandler.handleTextMessage` — should send BROADCAST_ENDED only to the sender when the channel is offline

---

## AC 대조

| AC | 커버하는 시나리오 |
| --- | --- |
| 오프라인 채널 전송 시 송신 연결에만 `BROADCAST_ENDED`를 보내고 아무에게도 전달하지 않는다 | `should send BROADCAST_ENDED only to the sender when the channel is offline` |
| 종료 훅 뒤 전송은 거부되고 연결은 열린다 | `should keep the connection open when a send is rejected after the end hook`; `onUnavailable` key 삭제 시나리오 |
| 같은 연결은 시작 훅 뒤 다시 메시지를 전달한다 | `should publish on the same connection after the start hook follows an end hook` |
| DB에 방송이 없고 키가 남으면 대조가 키를 지운다 | `should remove the live chat key when no live broadcast exists in the database` |
| DB에 방송이 있고 키가 없으면 대조가 키를 만든다 | `should set the live chat key when a live broadcast exists in the database` |
| 방송 종료 안내를 채팅 목록에 본인에게만 표시한다 | `should send BROADCAST_ENDED only to the sender when the channel is offline`; 기존 `ChatPanel`은 서버 `ERROR` 메시지를 목록에 표시한다 |

**커버리지:** AC 6개 / 시나리오 8개 / 미커버 0개

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-11-30). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — Given 오프라인 채널에 연결한 회원, When 보내면, Then 그 연결에만 `ERROR`(`BROADCAST_ENDED`, "방송이 종료되었습니다")이고 아무에게도 전달되지 않는다

✅ **충족**
- 테스트: `should send BROADCAST_ENDED only to the sender when the channel is offline` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:229-241`)
- 구현: `ChatService.isLive()` (`backend/src/main/java/com/livestream/chat/ChatService.java:27-29`), `ChatWebSocketHandler.handleTextMessage()` (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:79-84`)
- 근거: 테스트는 `chat:live:{channelId}` 키를 지운 뒤 전송하고, 송신자에게 정확한 type/code/message가 도착하며 다른 연결에는 메시지가 도착하지 않는 것을 확인한다. 구현은 키가 없으면 송신 세션에 ERROR를 보낸 뒤 반환해 Pub/Sub 발행 경로에 진입하지 않는다.

### AC 2 — Given 방송 중 채널에 연결한 회원, When 종료 훅 뒤에 보내면, Then `BROADCAST_ENDED`이고 연결은 열려 있다

✅ **충족**
- 테스트: `should keep the connection open when a send is rejected after the end hook` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:245-258`)
- 구현: `BroadcastService.end()`에서 DB 상태를 종료한 뒤 Redis 키를 지운다 (`backend/src/main/java/com/livestream/broadcast/BroadcastService.java:76-80`). WebSocket handler는 키가 없을 때 오류만 전송하고 세션 close를 호출하지 않는다 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:79-83`).
- 근거: 실제 시작·종료 service 경로를 호출한 뒤 동일 연결에 `BROADCAST_ENDED`가 오고 `isOpen()`이 true임을 확인한다.

### AC 3 — Given 그 연결, When 같은 채널의 시작 훅이 온 뒤 보내면, Then 같은 연결로 보낸 메시지가 전달된다

✅ **충족**
- 테스트: `should publish on the same connection after the start hook follows an end hook` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:261-277`)
- 구현: `BroadcastService.start()`는 신규 및 중복 시작 경로 모두에서 live 키를 기록한다 (`backend/src/main/java/com/livestream/broadcast/BroadcastService.java:65-74`).
- 근거: 하나의 `sender.session()`에서 종료 후 오류를 받은 다음 시작 훅을 호출하고, 이어 보낸 "다시 시작" 메시지가 같은 세션 수신 큐로 돌아오는 것을 확인한다.

### AC 4 — Given DB에는 진행 중 방송이 없는데 `chat:live:{채널ID}`가 남아 있음, When 대조가 돌면, Then 키가 지워진다

✅ **충족**
- 테스트: `should remove the live chat key when no live broadcast exists in the database` (`backend/src/test/java/com/livestream/broadcast/BroadcastIntegrationTest.java:154-162`)
- 구현: `BroadcastService.reconcile()`은 DB·MediaMTX 상태를 맞춘 뒤 `reconcileChatLiveKeys()`를 호출한다 (`backend/src/main/java/com/livestream/broadcast/BroadcastService.java:45-62`). 이 메서드는 DB live ID에 없는 Redis 키를 제거한다 (`.../BroadcastService.java:83-99`).
- 근거: 테스트는 채널에 live DB row가 없는 상태로 키를 넣고 실제 `reconcile()` 뒤 키가 없음을 확인한다.

### AC 5 — Given DB에는 진행 중 방송이 있는데 키가 없음, When 대조가 돌면, Then 키가 생긴다

✅ **충족**
- 테스트: `should set the live chat key when a live broadcast exists in the database` (`backend/src/test/java/com/livestream/broadcast/BroadcastIntegrationTest.java:165-174`)
- 구현: `reconcileChatLiveKeys()`는 DB의 live channel ID마다 `chat:live:{channelId}` 값을 기록한다 (`backend/src/main/java/com/livestream/broadcast/BroadcastService.java:83-91`).
- 근거: 테스트는 시작 훅으로 DB live row를 만든 뒤 Redis 키만 지우고, MediaMTX 대조 후 키가 다시 존재하는지 확인한다.

### AC 6 — Given 방송이 끝난 채널 페이지, When 회원이 보내면, Then 채팅 목록에 "방송이 종료되었습니다"가 본인에게만 보인다

⚠️ **부분 충족**
- 테스트: `should send BROADCAST_ENDED only to the sender when the channel is offline` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:229-241`)은 오류가 송신 연결에만 전달되는 것을 검증한다.
- 구현: `useChat`은 수신한 ERROR를 채팅 messages 배열에 추가한다 (`frontend/src/components/useChat.ts:25-44`). `ChatPanel`은 ERROR를 채팅 목록 안에 `role="status"` 행으로 렌더링하며, 회원 입력 폼은 그대로 렌더링한다 (`frontend/src/components/ChatPanel.tsx:52-65,73-100`).
- 근거: 화면 구현은 AC에 맞지만, 테스트 파일 검색 `rg -n 'BROADCAST_ENDED|ERROR' frontend/src/components/ChatPanel.test.tsx frontend/src/components/useChat.test.ts`에서 일치 항목이 없었다. 따라서 서버의 송신자 전용 전달은 검증됐으나, 실제 화면이 그 안내를 목록에 표시하는 연결 동작은 직접 테스트되지 않았다.

### 요약

AC 6개 중 — ✅ 5 / ⚠️ 1 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [예외] `ChatPanel` — should render the broadcast ended error only in the sender chat list while keeping the message input available

### 가짜 테스트 목록

발견 없음. AC 1·2·3 테스트는 실제 Redis 키, Redis Pub/Sub/WebSocket handler 흐름과 동일 세션을 사용한다. AC 4·5 테스트는 Testcontainers DB/Redis와 실제 `BroadcastService.reconcile()`를 호출한다.

### 실행한 명령 목록

1. `Get-Content C:\tdd-harness\agents\ac-verifier.md` → 독립 AC 검증 절차 확인
2. `gh issue view 64 --json number,title,body,state` → GitHub 이슈 AC 6개 확인
3. `Get-Content .claude/harness.json; Get-Content docs/result/scenarios/issue-64.md` → 설정과 시나리오·AC 대조표 확인
4. `rg -n 'isLive|BROADCAST_ENDED|handleTextMessage|sendError' ...; rg -n 'CHAT_LIVE|reconcileChatLiveKeys|void reconcile|private void start|private void end' ...; rg -n '<AC test names>' ...` → 구현과 7개 backend test display name 위치 확인
5. `Get-Content`로 backend 테스트 및 구현 파일의 해당 줄 확인 → 각 테스트의 실제 setup/assertion과 implementation path 확인
6. `rg -n 'BROADCAST_ENDED|ERROR' frontend/src/components/ChatPanel.test.tsx frontend/src/components/useChat.test.ts` → UI ERROR 전용 테스트 없음
7. `rg -n 'BROADCAST_ENDED|ERROR' frontend/src/components/useChat.ts frontend/src/components/ChatPanel.tsx; git status --short` → UI ERROR 렌더 경로 및 검증 중 worktree 상태 확인


## 보안 점검

- 🔴 즉시 수정 필요: 없음
- 🟡 권장 수정: 없음
- ⚪ 무시 가능: 없음
- 타입 검사: Java `compileJava compileTestJava` 통과, TypeScript `tsc -b` 통과
- 의존성 감사: `npm audit` — 취약점 0개
- 시크릿·개인정보 확인: 운영 소스에서 하드코딩된 시크릿 접두사와 `console` 로그 패턴을 찾지 못함
- `.env` 확인: 이슈 브랜치 변경에 `.env` 파일 없음
