# 이슈 #63 — 채널 페이지에서 채팅을 읽고, 회원은 쓴다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/63
> PRD: docs/result/prd/chat.md
> 담당: 미지정
> 상태: 시나리오 승인

---

## 시그니처

### 관련 ADR

- PRD C1: /ws/chat?channelId={채널ID} WebSocket 연결, 세션이 없으면 읽기 전용, 허용 목록 Origin과 채널을 핸드셰이크에서 확인한다.
- PRD C2: 확인된 메시지는 chat:{채널ID} Redis Pub/Sub 채널에 발행하고, 구독으로 돌아온 메시지를 해당 서버의 연결에 전달한다. 방별 연결 수의 0↔1 구독 전환은 방별 잠금 안에서 처리한다.
- PRD C3: 회원의 닉네임은 member:nickname:{회원ID}에서 읽고 없으면 DB에서 채워 쓴다. 방송 중 여부와 도배 제한은 #64·#66 범위다.

### 타입

    // com.livestream.chat
    class ChatHandshakeInterceptor implements HandshakeInterceptor {
        boolean beforeHandshake(ServerHttpRequest request,
                                ServerHttpResponse response,
                                WebSocketHandler handler,
                                Map<String, Object> attributes);
    }

    class ChatWebSocketHandler extends TextWebSocketHandler {
        void afterConnectionEstablished(WebSocketSession session);
        void handleTextMessage(WebSocketSession session, TextMessage message);
        void afterConnectionClosed(WebSocketSession session, CloseStatus status);
    }

    class ChatService {
        void send(long channelId, Long memberId, String text);
    }

    record ChatMessage(String type, String nickname, String text, String badge, long sentAt);

    // frontend/src/components/useChat.ts
    export interface ChatMessage {
      type: 'CHAT' | 'ERROR'
      nickname?: string
      text?: string
      badge: null
      sentAt?: number
      code?: 'LOGIN_REQUIRED' | 'INVALID_MESSAGE'
      message?: string
    }

    export function useChat(channelId: number): {
      messages: ChatMessage[]
      send(text: string): void
    }

    // frontend/src/components/ChatPanel.tsx
    interface ChatPanelProps {
      channelId: number
      onClose: () => void
    }

### 에러 케이스

| 상황 | 응답 | 전송 |
| ---- | ---- | ---- |
| 허용 목록 밖 Origin | HTTP 403 | 핸드셰이크 거부 |
| 없는 채널 ID | HTTP 404 | 핸드셰이크 거부 |
| 비로그인 연결에서 전송 | ERROR / LOGIN_REQUIRED | 해당 연결에만 전송 |
| 공백뿐이거나 200자를 초과한 메시지 | ERROR / INVALID_MESSAGE | 해당 연결에만 전송, 채팅방에 발행하지 않음 |

### 판단한 지점

- 화면은 기존 /login 경로를 사용한다. 인증 여부는 기존 fetchMe() 응답으로 구분한다.
- 회원 연결은 핸드셰이크에 붙은 로그인 Principal을 사용한다. 비로그인 연결은 채널 구독과 수신은 가능하지만 전송은 거부한다.
- 두 Spring 애플리케이션 컨텍스트를 각각 띄우고 공유 Redis를 쓰는 통합 테스트로 서버 간 전달과 구독 경쟁을 검증한다.

### 이 이슈에서 만들지 않는 것

- 방송 중 여부 확인, 도배 제한, 닉네임 변경 즉시 반영은 각각 #64, #66, #65 범위다.
- 자동 재연결과 연결 끊김 안내는 #68 범위다.
- 채팅 기록 저장, 이전 메시지 조회, 스트리머·봇 배지, 후원·채팅 설정은 이 이슈 범위가 아니다.

---

## 테스트 시나리오

### 정상

- [x] [정상] `ChatHandshakeInterceptor.beforeHandshake` — should accept a chat connection when the Origin is allowed and the channel exists
- [x] [정상] `ChatWebSocketHandler.afterConnectionEstablished` — should subscribe to the channel when its first local connection opens
- [x] [정상] `ChatService.send` — should publish a member message with the member nickname and null badge when connected clients are on both Spring instances
- [x] [정상] `ChatService.send` — should deliver a message only to same-channel connections when a member sends it
- [x] [정상] `ChatWebSocketHandler.afterConnectionClosed` — should retain the channel subscription and deliver a remote message when 50 connections repeatedly join and leave with one remaining
- [x] [정상] `useChat` — should keep only the latest 200 received chat messages when more than 200 messages arrive
- [x] [정상] `ChatPanel` — should clear the input and show the sent message at the end of the chat list when a member presses Enter
- [x] [정상] `ChatPanel` — should render the server-echoed member message after existing messages when a member submits a message through the WebSocket

### 경계

- [x] [경계] `ChatService.send` — should publish a message with exactly 200 visible characters when the message is at the maximum length
- [x] [경계] `ChatService.send` — should replace control characters with spaces and trim surrounding whitespace when a member sends a multiline message with padding
- [x] [경계] `ChatWebSocketHandler.afterConnectionClosed` — should unsubscribe from the channel when its last local connection closes

### 예외

- [x] [예외] `ChatHandshakeInterceptor.beforeHandshake` — should reject the connection with 403 when the Origin is not allowed
- [x] [예외] `ChatHandshakeInterceptor.beforeHandshake` — should reject the connection with 404 when the channel does not exist
- [x] [예외] `ChatService.send` — should send LOGIN_REQUIRED only to the sending connection when an anonymous connection sends a message
- [x] [예외] `ChatService.send` — should send INVALID_MESSAGE only to the sending connection when the message contains only whitespace
- [x] [예외] `ChatService.send` — should send INVALID_MESSAGE only to the sending connection when the message has 201 visible characters
- [x] [예외] `ChatPanel` — should show a login prompt instead of a message input when an anonymous visitor opens the channel page

---

## AC 대조

| AC | 커버하는 시나리오 |
| --- | --- |
| 허용 목록에 없는 Origin은 403 | `ChatHandshakeInterceptor.beforeHandshake` — should reject the connection with 403 when the Origin is not allowed |
| 없는 채널은 404 | `ChatHandshakeInterceptor.beforeHandshake` — should reject the connection with 404 when the channel does not exist |
| 비로그인 전송은 본인 연결에만 LOGIN_REQUIRED, 미전달 | `ChatService.send` — should send LOGIN_REQUIRED only to the sending connection when an anonymous connection sends a message |
| 서버 1 회원의 메시지를 양쪽 서버의 회원·비로그인 연결이 받음 | `ChatService.send` — should publish a member message with the member nickname and null badge when connected clients are on both Spring instances |
| 다른 채널 연결은 받지 않음 | `ChatService.send` — should deliver a message only to same-channel connections when a member sends it |
| "  안\n녕  "은 "안 녕"으로 전달 | `ChatService.send` — should replace control characters with spaces and trim surrounding whitespace when a member sends a multiline message with padding |
| 공백·201자는 거부, 200자 허용 | `ChatService.send` — should send INVALID_MESSAGE only to the sending connection when the message contains only whitespace; `ChatService.send` — should send INVALID_MESSAGE only to the sending connection when the message has 201 visible characters; `ChatService.send` — should publish a message with exactly 200 visible characters when the message is at the maximum length |
| 연결 50개의 동시 합류·이탈 뒤 남은 한 연결은 계속 받음 | `ChatWebSocketHandler.afterConnectionClosed` — should retain the channel subscription and deliver a remote message when 50 connections repeatedly join and leave with one remaining |
| 한 서버의 마지막 연결이 떨어지면 구독 해제 | `ChatWebSocketHandler.afterConnectionClosed` — should unsubscribe from the channel when its last local connection closes |
| 비로그인은 로그인 안내와 로그인 링크를 봄 | `ChatPanel` — should show a login prompt instead of a message input when an anonymous visitor opens the channel page |
| 회원이 Enter를 누르면 입력이 비고 자기 메시지가 목록 끝에 표시됨 | `ChatPanel` — should clear the input and show the sent message at the end of the chat list when a member presses Enter; `ChatPanel` — should render the server-echoed member message after existing messages when a member submits a message through the WebSocket |

**커버리지:** AC 11개 / 시나리오 17개 / 미커버 0개
---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-11-30). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — Given 허용 목록에 없는 `Origin`, When 채팅에 연결하면, Then 403이고 연결되지 않는다

✅ **충족**
- 테스트: `should reject the connection with 403 when the Origin is not allowed` (`backend/src/test/java/com/livestream/chat/ChatHandshakeInterceptorTest.java:65-74`)
- 구현: `ChatHandshakeInterceptor.beforeHandshake` (`backend/src/main/java/com/livestream/chat/ChatHandshakeInterceptor.java:29-35`), `/ws/chat` 경로 연결 (`backend/src/main/java/com/livestream/chat/ChatWebSocketConfig.java:25-30`)
- 근거: 허용되지 않은 Origin에서 인터셉터가 `false`를 반환하고 HTTP 403을 설정하는 단언이 있다. WebSocket 설정은 해당 인터셉터를 `/ws/chat` 핸들러에 연결한다. 이 테스트는 실제 네트워크 핸드셰이크 대신 인터셉터를 직접 호출한다.

### AC 2 — Given 없는 채널 ID, When 연결하면, Then 404다

✅ **충족**
- 테스트: `should reject the connection with 404 when the channel does not exist` (`backend/src/test/java/com/livestream/chat/ChatHandshakeInterceptorTest.java:76-86`)
- 구현: `ChatHandshakeInterceptor.beforeHandshake` (`backend/src/main/java/com/livestream/chat/ChatHandshakeInterceptor.java:37-41`)
- 근거: 허용 Origin에서 조회 결과가 비어 있을 때 연결을 거부하고 404를 설정하는 것을 단언한다. 잘못되거나 없는 `channelId`도 같은 404 분기로 처리한다.

### AC 3 — Given 비로그인 연결, When 메시지를 보내면, Then 그 연결에만 `ERROR`(`LOGIN_REQUIRED`)가 오고 아무에게도 전달되지 않는다

✅ **충족**
- 테스트: `should send LOGIN_REQUIRED only to the sending connection when an anonymous connection sends a message` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:279-292`)
- 구현: `ChatWebSocketHandler.handleTextMessage` (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:60-66`), 오류 전송과 Pub/Sub 발행 분기 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:123-130`)
- 근거: 발신 연결의 `type`/`code`가 `ERROR`/`LOGIN_REQUIRED`이고 같은 방의 다른 서버 연결 큐는 비어 있음을 확인한다. 비회원 분기에서 오류를 보낸 뒤 반환하므로 `ChatService.send`에 도달하지 않는다.

### AC 4 — Given 같은 채널에 회원 A(서버 1)와 비로그인 B(서버 2)가 연결, When A가 "안녕"을 보내면, Then A와 B 모두 `type: CHAT`, A의 닉네임, `text: "안녕"`, `badge: null`을 받는다

✅ **충족**
- 테스트: `should publish a member message with the member nickname and null badge when connected clients are on both Spring instances` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:218-238`)
- 구현: 별도 두 번째 Spring 컨텍스트 생성 및 첫 컨텍스트와 동일 Oracle·Redis 연결 (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:84-97`), Redis 발행 및 닉네임 조회 (`backend/src/main/java/com/livestream/chat/ChatService.java:26-39`), 구독 메시지를 로컬 연결에 전달 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:98-120`)
- 근거: 테스트는 두 번째 Spring 컨텍스트를 실제로 띄우며 두 컨텍스트가 같은 Redis 컨테이너 주소와 포트를 사용한다. 두 컨텍스트의 연결을 열고 첫 서버 핸들러로 보낸 뒤, 양쪽에서 `CHAT`, DB 닉네임, 본문, null 배지를 각각 확인한다. WebSocket 세션은 mock이지만 Redis Pub/Sub과 두 Spring 컨텍스트는 실제다.

### AC 5 — Given 채널 1과 채널 2에 각각 연결, When 채널 1에 보내면, Then 채널 2 연결은 아무것도 받지 않는다

✅ **충족**
- 테스트: `should deliver a message only to same-channel connections when a member sends it` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:240-251`)
- 구현: 방 ID별 로컬 연결 집합과 Redis 구독 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:46-58`, `98-111`), 채널 ID를 포함한 Pub/Sub 발행 (`backend/src/main/java/com/livestream/chat/ChatService.java:34-36`)
- 근거: 같은 채널 연결은 본문을 받고, 다른 채널 연결의 수신 큐는 제한 시간 내에도 비어 있음을 확인한다. 서로 다른 컨텍스트에서 열어 실제 공유 Redis Pub/Sub 채널 분리를 확인한다.

### AC 6 — Given 회원, When `"  안\n녕  "`을 보내면, Then `"안 녕"`으로 전달된다

✅ **충족**
- 테스트: `should replace control characters with spaces and trim surrounding whitespace when a member sends a multiline message with padding` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:267-277`)
- 구현: 입력 정규화 후 발행 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:68-79`, `136-138`)
- 근거: 실제 핸들러 입력에 줄바꿈과 앞뒤 공백을 넣고 다른 컨텍스트의 수신 메시지가 정확히 `안 녕`인지 확인한다.

### AC 7 — Given 회원, When 공백만 보내거나 보이는 글자 201자를 보내면, Then `ERROR`(`INVALID_MESSAGE`)이고 전달되지 않는다. 👍 200개는 전달된다

✅ **충족**
- 테스트: 공백 입력 (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:294-307`), 201자 입력 (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:309-322`), 정확히 200자 (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:253-265`)
- 구현: 정규화한 문자열의 `BreakIterator` 문자 수 검사 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:68-82`, `136-149`)
- 근거: 공백 전용과 201자는 발신 연결에만 `ERROR`/`INVALID_MESSAGE`가 오고 타 연결은 받지 않음을 검사한다. 200자는 별도 컨텍스트 연결에서 전체 본문을 받는다고 확인한다. 최대값과 그 직후 경계가 각각 포함되어 있다.

### AC 8 — Given 한 서버에서 채널 1 연결 50개가 동시에 붙었다 떨어지기를 반복한 뒤 하나만 남음, When 다른 서버에서 채널 1에 보내면, Then 남은 연결이 받는다(구독이 빠지지 않는다)

✅ **충족**
- 테스트: `should retain the channel subscription and deliver a remote message when 50 connections repeatedly join and leave with one remaining` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:329-358`)
- 구현: 방별 `ConcurrentMap.compute` 안에서 최초 구독·연결 추가와 연결 제거·마지막 구독 해지를 처리 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:46-58`, `85-96`)
- 근거: 50개 스레드가 시작 장벽 뒤 각 5회 연결·해지를 수행한다. 이후 남은 연결을 열고 두 번째 Spring 컨텍스트에서 보낸 메시지가 도착하는지 확인한다. 수신 성공이 경쟁 뒤 구독 유지의 동작 증거다.

### AC 9 — Given 한 서버의 채널 1 연결이 모두 떨어짐, Then 그 서버는 `chat:1`을 구독하지 않는다

✅ **충족**
- 테스트: `should unsubscribe from the channel when its last local connection closes` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:360-370`)
- 구현: 방별 연결 수가 0이 되면 Redis listener를 제거 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:85-96`)
- 근거: 연결 전 Redis `PUBSUB NUMSUB`가 1이 될 때까지 기다리고, 마지막 연결을 닫은 뒤 실제 Redis 구독 수가 0이 되는 것을 확인한다.

### AC 10 — Given 비로그인으로 연 채널 페이지, Then 입력창 대신 "로그인하고 채팅에 참여하세요"가 보이고, 누르면 로그인 화면으로 간다

✅ **충족**
- 테스트: `should show a login prompt instead of a message input when an anonymous visitor opens the channel page` (`frontend/src/components/ChatPanel.test.tsx:37-46`)
- 구현: `fetchMe` 결과로 입력창/링크를 선택 (`frontend/src/components/ChatPanel.tsx:18-20`, `68-75`)
- 근거: `fetchMe`가 401을 반환하도록 설정하고 안내 링크를 실제 클릭해 라우터의 로그인 화면으로 이동하는지, 입력창이 없는지 확인한다.

### AC 11 — Given 회원으로 연 채널 페이지, When 입력하고 Enter를 누르면, Then 입력창이 비고 채팅 목록 맨 아래에 내 메시지가 보인다

⚠️ **부분 충족**
- 테스트: `should clear the input and show the sent message at the end of the chat list when a member presses Enter` (`frontend/src/components/ChatPanel.test.tsx:48-73`)
- 구현: 폼 제출에서 `chat.send` 호출 후 입력값 초기화 (`frontend/src/components/ChatPanel.tsx:28-32`), 수신 메시지를 목록에 추가 (`frontend/src/components/useChat.ts:25-44`), 메시지 배열 순서대로 렌더 (`frontend/src/components/ChatPanel.tsx:52-65`)
- 근거: 테스트는 입력값 초기화와 텍스트 렌더를 확인하지만 `useChat`을 mock하고, mock의 `send`가 자체적으로 메시지 배열에 메시지를 추가한다 (`ChatPanel.test.tsx:10-11`, `48-55`). 따라서 실제 hook이 WebSocket으로 보내고 서버 응답을 받아 UI 목록 끝에 표시하는 연결은 검증하지 않는다. 또한 기존 메시지와 새 메시지 순서를 비교하지 않아 “맨 아래”도 직접 단언하지 않는다.
- 실행 근거: `npx vitest run src/components/ChatPanel.test.tsx src/components/useChat.test.ts` → 2개 파일, 3개 테스트 통과. 통과 결과만으로 위 mock 경로의 공백은 해소되지 않는다.

### 요약

AC 11개 중 — ✅ 10 / ⚠️ 1 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [x] [정상] `ChatPanel` — should render the server-echoed member message after existing messages when a member submits a message through the WebSocket

### 가짜 테스트 목록

- `frontend/src/components/ChatPanel.test.tsx:48-55` — `useChat` mock의 `send`가 테스트 자체의 `messages` 배열에 메시지를 넣는다. 컴포넌트가 그 값을 렌더하는 것은 확인하지만 서버 echo 경로는 확인하지 않는다. 실제 `useChat`과 가짜 WebSocket을 함께 사용해 submit의 전송 payload 및 CHAT 응답 후 목록 순서를 확인하도록 시나리오를 좁히면 된다.

### 실행한 명령 목록

1. `Get-Content .claude/harness.json` → `scenariosDir`가 `docs/result/scenarios`임을 확인.
2. `gh issue view 63` → GitHub API 연결 실패(`error connecting to api.github.com`, 네트워크 연결 또는 GitHub 상태 확인 안내). AC 원문은 로컬 `docs/result/issues.md:621-632`와 승인 시나리오 문서의 AC 대조표에서 확인했다.
3. `Get-Content docs/result/scenarios/issue-63.md` → 테스트 시나리오 16개와 AC 대조표 11개를 확인.
4. `rg -n ... docs/result/issues.md backend/src/test frontend/src --glob '*Chat*' --glob '*chat*'` → 16개 시나리오에 대응하는 백엔드 및 프론트 테스트 이름/파일을 찾음.
5. `Get-Content` (줄 번호 출력) — `ChatHandshakeInterceptorTest.java`, `ChatWebSocketIntegrationTest.java`, chat 구현 파일, `ChatPanel.test.tsx`, `ChatPanel.tsx`, `useChat.test.ts`, `useChat.ts` → 각 AC의 테스트 본문, 단언, 구현을 대조함.
6. `rg -n 'ws/chat|authorizeHttpRequests' backend/src/main/java` → WebSocket 경로 등록 및 보안 GET permit 설정 확인.
7. `npx vitest run src/components/ChatPanel.test.tsx src/components/useChat.test.ts` → 성공, 2개 파일/3개 테스트 통과.
8. `./gradlew.bat test --tests "ChatHandshakeInterceptorTest" --tests "ChatWebSocketIntegrationTest"` → JAVA_HOME 미설정 및 PATH의 `java` 부재로 실행 실패.
9. `$env:JAVA_HOME='C:\Users\USER\.jdks\liberica-21.0.7'; .\gradlew.bat test --tests "ChatHandshakeInterceptorTest" --tests "ChatWebSocketIntegrationTest"` → Gradle wrapper lock 파일(`C:\Users\USER\.gradle\wrapper\dists\...zip.lck`) 접근 거부로 실행 실패. 저장소의 기존 Green 보고에는 전체 백엔드 테스트 성공이 기록되어 있으나, 이 verifier 실행에서는 재확인하지 못했다.
10. `rg -n '^## AC 검증' docs/result/scenarios/issue-63.md` → 기존 AC 검증 절이 없어 새 `## AC 검증`으로 기록.


---

## AC 검증 (재검증 2026-11-30)

> `harness:ac-verifier` 재검증 원문 (2026-11-30). 첫 판정은 보존한다. 구현자는 고치지 않는다.

### AC 1 — 허용 목록 밖 Origin 연결은 403으로 거부된다

✅ **충족**
- 테스트: `should reject the connection with 403 when the Origin is not allowed` (`backend/src/test/java/com/livestream/chat/ChatHandshakeInterceptorTest.java:65-74`)
- 구현: `ChatHandshakeInterceptor.beforeHandshake` (`backend/src/main/java/com/livestream/chat/ChatHandshakeInterceptor.java:29-35`), 핸들러 등록 (`backend/src/main/java/com/livestream/chat/ChatWebSocketConfig.java:25-30`)
- 근거: 거부 결과와 403을 단언하며, `/ws/chat` 등록에 인터셉터가 연결돼 있다. 네트워크 핸드셰이크 자체는 아닌 인터셉터 단위 테스트다.

### AC 2 — 없는 채널 ID 연결은 404다

✅ **충족**
- 테스트: `should reject the connection with 404 when the channel does not exist` (`backend/src/test/java/com/livestream/chat/ChatHandshakeInterceptorTest.java:76-86`)
- 구현: `ChatHandshakeInterceptor.beforeHandshake` (`backend/src/main/java/com/livestream/chat/ChatHandshakeInterceptor.java:37-41`)
- 근거: 채널 조회가 비었을 때 연결 거부와 404를 단언한다.

### AC 3 — 비로그인 전송은 발신 연결에만 LOGIN_REQUIRED를 보내고 전달하지 않는다

✅ **충족**
- 테스트: `should send LOGIN_REQUIRED only to the sending connection when an anonymous connection sends a message` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:279-292`)
- 구현: 비회원 조기 반환 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:60-66`)
- 근거: 발신 연결의 `ERROR`/`LOGIN_REQUIRED`와 상대 연결의 빈 큐를 확인한다.

### AC 4 — 두 Spring 서버의 같은 채널 연결이 회원 메시지의 본문·닉네임·null 배지를 받는다

✅ **충족**
- 테스트: `should publish a member message with the member nickname and null badge when connected clients are on both Spring instances` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:218-238`)
- 구현: 두 번째 Spring context와 동일 Redis endpoint (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:84-97`), 발행 및 구독 전달 (`backend/src/main/java/com/livestream/chat/ChatService.java:26-39`, `backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:98-120`)
- 근거: 분리된 Spring context 둘이 동일 Testcontainers Redis를 공유하고, 두 세션 모두 기대한 필드를 받는다. 세션은 mock이지만 Redis Pub/Sub은 실제다.

### AC 5 — 다른 채널 연결에는 메시지가 전달되지 않는다

✅ **충족**
- 테스트: `should deliver a message only to same-channel connections when a member sends it` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:240-251`)
- 구현: 채널별 로컬 연결 관리와 채널별 Redis topic (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:46-58`, `98-111`; `backend/src/main/java/com/livestream/chat/ChatService.java:34-36`)
- 근거: 같은 채널 수신 및 다른 채널 큐가 비어 있음을 확인한다.

### AC 6 — 줄바꿈과 앞뒤 공백은 정규화된다

✅ **충족**
- 테스트: `should replace control characters with spaces and trim surrounding whitespace when a member sends a multiline message with padding` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:267-277`)
- 구현: 정규화 후 유효성 검사와 발행 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:68-79`, `136-138`)
- 근거: 입력 `"  안\n녕  "`의 실제 수신 본문이 `"안 녕"`임을 검사한다.

### AC 7 — 공백·201자는 거부되고 200자는 전달된다

✅ **충족**
- 테스트: 공백 (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:294-307`), 201자 (`:309-322`), 200자 (`:253-265`)
- 구현: `BreakIterator` 문자 길이 검사 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:68-82`, `140-149`)
- 근거: 거부 코드와 타 연결 미전달, 최대 길이 전달을 각각 확인한다.

### AC 8 — 50개 연결의 반복 경쟁 뒤 남은 연결이 원격 메시지를 받는다

✅ **충족**
- 테스트: `should retain the channel subscription and deliver a remote message when 50 connections repeatedly join and leave with one remaining` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:329-358`)
- 구현: 채널별 `compute` 안에서 0→1 구독 및 1→0 해지 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:46-58`, `85-96`)
- 근거: 50개 worker가 장벽 뒤 다섯 번씩 join/leave한 후 남긴 세션이 두 번째 context의 메시지를 받는다.

### AC 9 — 한 서버의 마지막 연결이 닫히면 Redis 구독이 해지된다

✅ **충족**
- 테스트: `should unsubscribe from the channel when its last local connection closes` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:360-370`)
- 구현: 방의 마지막 세션 제거 시 listener 제거 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:85-96`)
- 근거: Redis `PUBSUB NUMSUB`가 연결 후 1, 마지막 close 후 0임을 확인한다.

### AC 10 — 비로그인은 로그인 안내 링크를 보고, 클릭하면 로그인 화면으로 간다

✅ **충족**
- 테스트: `should show a login prompt instead of a message input when an anonymous visitor opens the channel page` (`frontend/src/components/ChatPanel.test.tsx:70-79`)
- 구현: 회원 데이터 기반 입력창/로그인 링크 선택 (`frontend/src/components/ChatPanel.tsx:18-20`, `68-75`)
- 근거: 401 사용자로 렌더해 링크를 누르고 로그인 라우트와 입력창 부재를 단언한다.

### AC 11 — 회원이 입력하고 Enter를 누르면 입력이 비고 본인 메시지가 목록 맨 아래 표시된다

✅ **충족**
- 테스트: `should clear the input and show the sent message at the end of the chat list when a member presses Enter` (`frontend/src/components/ChatPanel.test.tsx:81-93`); `should render the server-echoed member message after existing messages when a member submits a message through the WebSocket` (`frontend/src/components/ChatPanel.test.tsx:95-111`)
- 구현: 폼 submit 시 `chat.send`와 입력 초기화 (`frontend/src/components/ChatPanel.tsx:28-32`), 실제 `useChat` hook이 WebSocket으로 보내고 수신 메시지를 배열에 추가 (`frontend/src/components/useChat.ts:20-61`), 배열 순서대로 화면에 표시 (`frontend/src/components/ChatPanel.tsx:52-65`)
- 근거: ChatPanel 테스트에서 `useChat` mock은 제거되어 있다 (`ChatPanel.test.tsx:10-11`). 가짜 WebSocket으로 기존 CHAT을 받은 뒤 submit이 보낸 JSON payload를 확인하고, 서버 echo를 이벤트로 전달해 목록의 두 항목이 `[기존, 새 메시지]` 순서임을 직접 단언한다. 앞선 AC 테스트는 입력이 비워지는 것도 검사한다. 테스트가 실제 서버 대신 FakeWebSocket을 사용하지만 hook과 UI 경로는 실제 구현을 탄다.

### 요약

AC 11개 중 — ✅ 11 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음.

### 가짜 테스트 목록

이번 재검증에서 AC 11의 기존 mock 경로를 제거한 테스트를 확인했다. 새 테스트는 실제 `useChat`과 `ChatPanel`을 렌더하고 FakeWebSocket 이벤트로 서버 echo를 전달해 send payload와 기존 메시지 뒤의 순서를 단언한다. 서버 측 실제 수신 경로는 AC 4의 두 Spring context/Redis 통합 테스트가 별도로 검증한다.

### 실행한 명령 목록

1. `Get-Content docs/result/scenarios/issue-63.md` → 기존 11개 AC 판정 및 승인 시나리오 17개를 확인. 신규 시나리오는 아직 unchecked였으므로 테스트 대응 확인 뒤 checked로 표시했다.
2. `Get-Content frontend/src/components/ChatPanel.test.tsx` (줄 번호 출력) → useChat mock 제거, FakeWebSocket send/receive 구현, AC 11 테스트가 기존/신규 순서를 직접 단언하는 코드 확인.
3. `Get-Content frontend/src/components/useChat.test.ts` (줄 번호 출력) → 별도 useChat 메시지 수신 경로 테스트도 FakeWebSocket을 사용하는 것을 확인.
4. `npx vitest run src/components/ChatPanel.test.tsx` → 통과, 1개 파일/3개 테스트.
5. `gh issue view 63` → api.github.com 연결 실패. 기존 로컬 `docs/result/issues.md:621-632` AC와 대조했다.
6. `git log -1 --oneline` → 테스트 커밋 `1910155 test: verify chat websocket echo order` 확인.

---

## 보안 점검 (2026-11-30)

### 결과

- 🔴 즉시 수정: TypeScript 타입 오류 2건. 두 테스트 더블의 constructor parameter property가 `erasableSyntaxOnly` 설정에서 TS1294를 냈다. `ChatPanel.test.tsx`의 신규 테스트와 기존 `useChat.test.ts`에서 일반 필드 선언과 생성자 대입으로 변경했다. 승인 후 커밋 `a20d756 test: fix websocket mock type errors`로 기록했다.
- 🟡 권장 수정: 없음.
- ⚪ 무시 가능: 없음. 반복 취약점 예외 대장은 비어 있어 기록할 항목이 없다.
- 의존성 감사: `npm audit` — 취약점 0건. 샌드박스 DNS 제한으로 첫 시도는 registry에 연결하지 못했고, 승인된 네트워크 실행으로 완료했다.
- 비밀값·로그 검사: 소스 경로에서 시크릿 대입, 알려진 시크릿 접두사, `console.log/info/debug` 패턴이 없었다. 작업 브랜치 변경에 `.env` 파일도 없다.
- 타입 재검사: 백엔드 `compileJava compileTestJava` 성공(UP-TO-DATE), 프론트 `npx tsc -b` 성공.
- 테스트 재검사: 관련 프론트 테스트 2개 파일/4개 테스트 통과, 프론트 전체 29개 파일/180개 테스트 통과, 백엔드 전체 Gradle test 성공(UP-TO-DATE).

### Refactor 점검

이번 이슈의 소스 파일을 CLAUDE.md 컨벤션 및 PRD C1~C3에 따라 확인했다. 안전망 테스트가 없는 파일은 수정하지 않았고, 근거 있는 구조 개선 대상도 없어 리팩토링은 생략했다.
