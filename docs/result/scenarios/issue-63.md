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

- [ ] [정상] `ChatHandshakeInterceptor.beforeHandshake` — should accept a chat connection when the Origin is allowed and the channel exists
- [ ] [정상] `ChatWebSocketHandler.afterConnectionEstablished` — should subscribe to the channel when its first local connection opens
- [ ] [정상] `ChatService.send` — should publish a member message with the member nickname and null badge when connected clients are on both Spring instances
- [ ] [정상] `ChatService.send` — should deliver a message only to same-channel connections when a member sends it
- [ ] [정상] `ChatWebSocketHandler.afterConnectionClosed` — should retain the channel subscription and deliver a remote message when 50 connections repeatedly join and leave with one remaining
- [ ] [정상] `useChat` — should keep only the latest 200 received chat messages when more than 200 messages arrive
- [ ] [정상] `ChatPanel` — should clear the input and show the sent message at the end of the chat list when a member presses Enter

### 경계

- [ ] [경계] `ChatService.send` — should publish a message with exactly 200 visible characters when the message is at the maximum length
- [ ] [경계] `ChatService.send` — should replace control characters with spaces and trim surrounding whitespace when a member sends a multiline message with padding
- [ ] [경계] `ChatWebSocketHandler.afterConnectionClosed` — should unsubscribe from the channel when its last local connection closes

### 예외

- [ ] [예외] `ChatHandshakeInterceptor.beforeHandshake` — should reject the connection with 403 when the Origin is not allowed
- [ ] [예외] `ChatHandshakeInterceptor.beforeHandshake` — should reject the connection with 404 when the channel does not exist
- [ ] [예외] `ChatService.send` — should send LOGIN_REQUIRED only to the sending connection when an anonymous connection sends a message
- [ ] [예외] `ChatService.send` — should send INVALID_MESSAGE only to the sending connection when the message contains only whitespace
- [ ] [예외] `ChatService.send` — should send INVALID_MESSAGE only to the sending connection when the message has 201 visible characters
- [ ] [예외] `ChatPanel` — should show a login prompt instead of a message input when an anonymous visitor opens the channel page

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
| 회원이 Enter를 누르면 입력이 비고 자기 메시지가 목록 끝에 표시됨 | `ChatPanel` — should clear the input and show the sent message at the end of the chat list when a member presses Enter |

**커버리지:** AC 11개 / 시나리오 16개 / 미커버 0개
