# 이슈 #65 — 로그인이 풀리면 채팅이 읽기 전용이 되고, 바꾼 닉네임은 다음 메시지부터 보인다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/65
> PRD: `docs/result/prd/chat.md`
> 담당: chat
> 상태: 시나리오 승인

---

## 시그니처

### 관련 ADR

PRD chat C3 결정에 따라 WebSocket 연결의 세션 ID로 Redis Spring Session 키를 검사하고, 닉네임은 `member:nickname:{회원ID}`에서 읽는다. 닉네임 캐시가 없으면 DB에서 읽어 캐운다.

### 타입

```java
// com.livestream.chat
enum ChatSendResult { SENT, LOGIN_REQUIRED }

ChatSendResult ChatService.send(long channelId, long memberId, String sessionId, String text);
```

```java
// com.livestream.member
MemberResponse MemberService.changeNickname(long memberId, ChangeNicknameRequest request);
```

```typescript
// frontend/src/components/useChat.ts
interface UseChatResult {
  messages: ChatMessage[]
  send(text: string): void
  loginRequired: boolean
}
```

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| ---- | --------- | ---- |
| 연결에 붙은 세션이 삭제됨 | LOGIN_REQUIRED | WebSocket ERROR |

### 컴포넌트 Props

기존 `ChatPanelProps`를 유지한다. LOGIN_REQUIRED 수신은 hook 상태로 표현하고 입력창 대신 로그인 안내 링크를 표시한다.

### 이 이슈에서 만들지 않는 것

도배 제한과 방송 상태 검사는 기존 경로를 유지한다. 비밀번호 변경 외 회원 세션 무효화 동작은 변경하지 않는다.

---

## 테스트 시나리오

### 정상

- [x] [정상] `ChatWebSocketHandler` — should publish a message from the current session after another session is invalidated by password change
- [x] [정상] `ChatWebSocketHandler` — should deliver the changed nickname on the next message through the same connection
- [x] [정상] `ChatWebSocketHandler` — should load and cache the database nickname when the nickname cache is missing

### 경계

- [x] [경계] `ChatPanel` — should replace the message input with the login prompt after receiving LOGIN_REQUIRED

### 예외

- [x] [예외] `ChatWebSocketHandler` — should reject a message with LOGIN_REQUIRED after the sending session is logged out

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --------- | ------------------------ |
| 비밀번호 변경 후 B는 거부되고 A는 전달된다 | 테스트 | 현재 세션 A 발행과 무효화된 세션 B의 LOGIN_REQUIRED 및 미전달을 확인 |
| 로그아웃한 세션으로 보내면 LOGIN_REQUIRED | 테스트 | 로그아웃 후 같은 연결에서 보낸 메시지의 에러 코드 확인 |
| LOGIN_REQUIRED를 받은 채널 페이지 입력창은 로그인 안내로 바뀐다 | 테스트 | LOGIN_REQUIRED 수신 후 입력창이 사라지고 안내 링크가 보이는지 확인 |
| 닉네임 변경 후 같은 연결의 다음 메시지에는 새 닉네임이 전달된다 | 테스트 | 변경 전후 연결을 유지하고 다음 메시지 닉네임 확인 |
| 닉네임 캐시가 없으면 DB 닉네임으로 전달하고 키를 채운다 | 테스트 | 캐시 키 삭제 후 전달 닉네임과 Redis 저장 값 확인 |

**커버리지:** AC 5개 / 시나리오 5개 / 미커버 0개 / 테스트 아닌 확인 0개
