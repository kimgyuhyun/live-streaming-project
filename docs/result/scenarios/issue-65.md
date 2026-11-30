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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-01). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — 비밀번호 변경 후 B는 거부되고 A는 전달된다

✅ 충족
- 테스트: `should publish a message from the current session after another session is invalidated by password change` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:374`)
- 구현: `ChatService.send`가 세션 저장소에서 활성 세션을 확인하고, 없는 세션은 `LOGIN_REQUIRED`로 반환 (`backend/src/main/java/com/livestream/chat/ChatService.java:53-55`); WebSocket handler가 해당 오류를 보낸다 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:86-89`)
- 근거: 실제 로그인으로 A·B 세션을 만든 후 A 세션을 유지한 비밀번호 변경을 실행한다. B의 세션 삭제를 저장소에서 확인하고, B의 전송은 `LOGIN_REQUIRED`이며 그 직후 다른 메시지가 오지 않음을 확인한다. 이어 A 전송이 자기 연결에 전달된다 (`ChatWebSocketIntegrationTest.java:378-396`).

### AC 2 — 로그아웃한 세션으로 보내면 LOGIN_REQUIRED다

✅ 충족
- 테스트: `should reject a message with LOGIN_REQUIRED after the sending session is logged out` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:400`)
- 구현: 핸드셰이크에서 HTTP 세션 ID를 연결 속성에 보관 (`backend/src/main/java/com/livestream/chat/ChatHandshakeInterceptor.java:47-52`); `ChatService.send`가 삭제된 세션을 거부하고 handler가 오류 프레임을 전송한다 (`ChatService.java:53-55`, `ChatWebSocketHandler.java:68-70,86-89`)
- 근거: 테스트에서 실제 로그인 세션으로 로그아웃 endpoint를 호출한 다음 동일 세션 ID가 붙은 기존 WebSocket 연결로 보내고 `LOGIN_REQUIRED` 코드를 검사한다 (`ChatWebSocketIntegrationTest.java:402-411`).

### AC 3 — LOGIN_REQUIRED를 받은 채널 페이지 입력창은 로그인 안내로 바뀐다

✅ 충족
- 테스트: `should replace the message input with the login prompt after receiving LOGIN_REQUIRED` (`frontend/src/components/ChatPanel.test.tsx:115`)
- 구현: `useChat`이 오류 코드 수신 때 `loginRequired`를 활성화 (`frontend/src/components/useChat.ts:30-33`); `ChatPanel`은 이를 익명 상태와 같이 처리해 입력창 대신 로그인 링크를 렌더한다 (`frontend/src/components/ChatPanel.tsx:68-72`)
- 근거: 회원 입력창이 먼저 표시되는 것을 기다린 다음 WebSocket에 `LOGIN_REQUIRED` 프레임을 전달하고, 입력창 부재와 로그인 링크 존재를 확인한다 (`ChatPanel.test.tsx:116-123`).

### AC 4 — 닉네임 변경 후 같은 연결의 다음 메시지는 새 닉네임으로 전달된다

✅ 충족
- 테스트: `should deliver the changed nickname on the next message through the same connection` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:415`)
- 구현: 닉네임 DB 업데이트 후 `member:nickname:{회원ID}` 값을 새 닉네임으로 갱신 (`backend/src/main/java/com/livestream/member/MemberService.java:105-108`); 전송 시 채팅 Lua 스크립트가 이 캐시를 메시지에 넣는다 (`backend/src/main/java/com/livestream/chat/ChatService.java:58-63,74-83`)
- 근거: 기존 캐시에 이전 닉네임을 넣고 같은 WebSocket 연결을 유지한 채 닉네임을 바꾼 후 메시지를 보내, 전달된 닉네임을 DB의 변경된 값과 비교한다 (`ChatWebSocketIntegrationTest.java:417-430`).

### AC 5 — 닉네임 캐시가 없으면 DB에서 읽어 전달하고 캐시한다

✅ 충족
- 테스트: `should load and cache the database nickname when the nickname cache is missing` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:434`)
- 구현: Lua 스크립트의 캐시 누락 결과에서 DB 닉네임을 읽어 Redis에 채운 뒤 다시 발행한다 (`backend/src/main/java/com/livestream/chat/ChatService.java:58-63`)
- 근거: 테스트가 캐시 키를 지운 뒤 전송하고, 수신 메시지의 닉네임과 Redis에 채워진 값을 각각 DB 닉네임과 대조한다 (`ChatWebSocketIntegrationTest.java:436-445`).

### 요약

AC 5개 중 — ✅ 5 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

없음. 관련 테스트는 기대 결과를 실제 WebSocket 메시지·렌더링 상태·Redis 값을 통해 확인한다.

### 실행한 명령 목록

1. `Get-Content C:/tdd-harness/agents/ac-verifier.md` → 독립 AC 검증 절차와 출력 형식 확인.
2. `Get-Content docs/result/scenarios/issue-65.md` → 승인 시나리오 및 AC 대조표 확인.
3. `git diff main...HEAD --stat` → #65 변경 파일 범위 확인.
4. `gh issue view 65 --json title,body,url` → 원격 이슈의 AC 5개 확인.
5. `rg -n 'LOGIN_REQUIRED|sessionId|ChatSendResult|sendScript|member:nickname|changeNickname' backend/src/main/java/com/livestream/chat/ChatHandshakeInterceptor.java backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java backend/src/main/java/com/livestream/chat/ChatService.java backend/src/main/java/com/livestream/member/MemberService.java` → 세션 ID 전달·검사, 오류 코드, 닉네임 캐시 경로 확인.
6. `rg -n -C 6 'should publish a message from the current session|should reject a message with LOGIN_REQUIRED after the sending session is logged out|should deliver the changed nickname|should load and cache' backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java` → 세션 무효화·로그아웃·닉네임 변경·캐시 누락 테스트 본문 확인.
7. `rg -n -C 6 'replace the message input with the login prompt after receiving LOGIN_REQUIRED' frontend/src/components/ChatPanel.test.tsx` → 화면 전환 테스트 확인.
8. `rg -n -C 3 'redis.opsForValue\\(\\).set\\(NICKNAME_KEY_PREFIX|LOGIN_REQUIRED|assertThat\\(takeMessage\\(other\\)|assertThat\\(takeMessage\\(current\\)|sessionRepository.findById\\(sessionId\\)|result == 1|assertThat\\(redis.opsForValue' backend/src/main/java/com/livestream/member/MemberService.java backend/src/main/java/com/livestream/chat/ChatService.java backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java` → 각 조건의 코드·테스트 단언 줄 확인.
9. `rg -n -C 2 'setLoginRequired|loginRequired|isAnonymous \\|\\|' frontend/src/components/useChat.ts frontend/src/components/ChatPanel.tsx` 및 `rg -n -C 2 'LOGIN_REQUIRED|input.*null|login prompt' frontend/src/components/ChatPanel.test.tsx` → 화면 상태와 테스트 단언 확인.

---

## 보안 점검 (2026-12-01)

### 결과

- 🔴 즉시 수정: 없음. 백엔드 `compileJava compileTestJava`와 프론트 `npx tsc -b` 통과, 타입 오류 0건.
- 🟡 권장 수정: 없음.
- ⚪ 무시 가능: 없음. `npm audit --json`에서 취약점 0건(운영·개발 포함 의존성 166개).
- 비밀값·로그 검사: `backend/src/main`, `frontend/src`에서 비밀값 대입·알려진 시크릿 접두사·`console.log/info/debug`·logger 호출 검색 결과 없음. 작업 브랜치에서 `.env` 파일 변경도 없음.
- 전체 테스트: 백엔드 Gradle 테스트 성공(616개), 프론트 Vitest 성공(188개). 저장소 전체 804개 테스트 통과.
- E2E: `frontend/playwright.config.ts`가 없어 실행하지 않음.

### Refactor 점검

`main...HEAD`의 구현 파일(ChatHandshakeInterceptor, ChatService, ChatSendResult, ChatWebSocketHandler, MemberService, useChat, ChatPanel)을 중복·이름·책임·복잡도·컨벤션 기준으로 확인했다. 안전망 테스트가 있고 새 코드의 책임이 분리되어 있어 동작을 바꾸지 않는 추가 리팩토링 대상은 없었다. 구현 파일은 수정하지 않았다. Green에서 백엔드 전체 테스트 616개와 프론트 전체 188개가 통과한 것을 기준·종료 상태로 확인했다.

## Red 기록

> 새 하네스 규칙 적용에 맞춰 Red 이후에 보충한 기록이다. 기존 구현으로 통과하는 시나리오는 Red 전에 선언되지 않았다.

### 기존 구현으로 통과
- `should load and cache the database nickname when the nickname cache is missing` — `backend/src/main/java/com/livestream/chat/ChatService.java:32-36` (#63)

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
- `should deliver the changed nickname on the next message through the same connection` — 원인: 이전 닉네임 캐시를 준비하기 전에 호출함 / 고친 것: 준비 순서 / `main` 구현에서는 이전 닉네임이 전달되어 실패하고 #65 구현에서는 통과함.
