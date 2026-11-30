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
// 시작 시 Redis에 chat:live:{channelId}를 기록하고 종료 시 삭제한다.
```

```java
// com.livestream.chat.ChatService
boolean send(long channelId, Long memberId, String text);
// false는 방송 종료 상태이며, 메시지를 발행하지 않는다.
```

```java
// com.livestream.chat.ChatWebSocketHandler
void handleTextMessage(WebSocketSession session, TextMessage message);
// 로그인·메시지 검증 후 send가 false면 해당 연결에만
// ERROR(BROADCAST_ENDED, "방송이 종료되었습니다")를 보내고 연결은 유지한다.
```

```typescript
// frontend/src/components/useChat.ts
interface ChatMessage { type: 'CHAT' | 'NOTICE' | 'ERROR'; code?: string; message?: string; text?: string; nickname?: string; }
// ERROR는 메시지 목록에 안내용 행으로 추가하고 input 상태는 변경하지 않는다.
```

### 에러 케이스

| 상황 | 에러 코드 | 전달 |
| ---- | --------- | ---- |
| 로그인 회원이 방송 중이 아닌 채널에 보냄 | `BROADCAST_ENDED` | 송신 연결만 |

### 컴포넌트 Props

기존 `ChatPanel` 및 `useChat` 공개 Props/반환 형태를 유지한다.

### 이 이슈에서 만들지 않는 것

로그인 만료, 도배 제한 및 메시지 저장은 이슈 범위가 아니다.

---

## 테스트 시나리오

### 정상

- [ ] [정상] `ChatWebSocketHandler.handleTextMessage` — should publish a member message when the channel is live
- [ ] [정상] `BroadcastService.onAvailable` — should set the live chat key when the broadcast starts
- [ ] [정상] `BroadcastService.onAvailable` — should restore the live chat key when the broadcast is already running
- [ ] [정상] `ChatPanel` — should render the broadcast ended notice only in the sender message list

### 경계

- [ ] [경계] `ChatWebSocketHandler.handleTextMessage` — should keep the connection open when a send is rejected after the end hook
- [ ] [경계] `ChatWebSocketHandler.handleTextMessage` — should publish on the same connection after the start hook follows an end hook
- [ ] [경계] `BroadcastService.reconcile` — should remove the live chat key when no live broadcast exists in the database
- [ ] [경계] `BroadcastService.reconcile` — should set the live chat key when a live broadcast exists in the database`r`n- [ ] [경계] `BroadcastService.onUnavailable` — should remove the live chat key when the unavailable hook ends the broadcast

### 예외

- [ ] [예외] `ChatWebSocketHandler.handleTextMessage` — should send BROADCAST_ENDED only to the sender when the channel is offline

---

## AC 대조

| AC | 커버하는 시나리오 |
| --- | --- |
| 오프라인 채널 전송 시 송신 연결에만 `BROADCAST_ENDED`를 보내고 아무에게도 전달하지 않는다 | `should send BROADCAST_ENDED only to the sender when the channel is offline` |
| 종료 훅 뒤 전송은 거부되고 연결은 열린다 | `should keep the connection open when a send is rejected after the end hook` |
| 같은 연결은 시작 훅 뒤 다시 메시지를 전달한다 | `should publish on the same connection after the start hook follows an end hook` |
| DB에 방송이 없고 키가 남으면 대조가 키를 지운다 | `should remove the live chat key when no live broadcast exists in the database` |
| DB에 방송이 있고 키가 없으면 대조가 키를 만든다 | `should set the live chat key when a live broadcast exists in the database` |
| 방송 종료 안내를 채팅 목록에 본인에게만 표시한다 | `should send BROADCAST_ENDED only to the sender when the channel is offline` (기존 ChatPanel이 서버 ERROR를 메시지 목록에 표시) |

**커버리지:** AC 6개 / 시나리오 8개 / 미커버 0개


