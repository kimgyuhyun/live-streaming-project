# 이슈 #67 — 스트리머는 스튜디오에서도 채팅하고, 스트리머 표시가 붙는다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/67
> PRD: `docs/result/prd/chat.md`
> 담당: chat
> 상태: 시나리오 승인

## 시그니처

### 관련 ADR

PRD C1의 WebSocket 경로 `/ws/chat?channelId={id}`와 프론트엔드 `useChat(channelId)`를 두 화면에서 사용한다. C2에 따라 채팅방의 모든 연결에 Redis Pub/Sub(서버 간 메시지 발행과 구독)로 메시지를 전달한다. C3에 따라 `beforeHandshake(...)`에서 이미 조회한 채널 주인 ID를 연결 속성에 넣고, 보낼 때 로그인한 회원 ID와 비교한다. 기존 Redis Lua 스크립트(서버에서 원자적으로 실행하는 명령 묶음)가 판정에 따른 `badge`를 포함해 발행한다.

```java
// ChatService
public ChatSendResult send(long channelId, long memberId, String sessionId, String text, boolean streamer);
```

```typescript
// useChat.ts의 ChatMessage 중 변경된 필드
interface ChatMessage {
  badge: 'STREAMER' | null
}

// StudioBroadcastPage.tsx 내부 StudioChat의 props
function StudioChat(props: { channelId: number; settings: ChatSettings }): ReactNode
```

`badge`는 채널 주인의 메시지에 `"STREAMER"`, 다른 메시지에 `null`을 전달한다. 채팅의 연결, 로그인과 방송 상태에 기존 오류를 사용한다. 스튜디오 채팅 ⋮ 메뉴와 빠른 설정의 저장·적용은 #57 범위다.

## 테스트 시나리오

### 정상

- [x] [정상] `ChatHandshakeInterceptor.beforeHandshake` — should store the channel owner on the connection after one channel lookup
- [x] [정상] `ChatService.send` — should broadcast the streamer badge to all room connections when the channel owner sends a message
- [x] [정상] `StudioBroadcastPage` — should display a viewer message from the channel page in the studio chat
- [x] [정상] `StudioBroadcastPage` — should display a studio message with the streamer badge in the channel chat
- [x] [정상] `ChatPanel` — should show the streamer badge beside only the nickname of the marked message in a mixed chat list

### 경계

- [x] [경계] `ChatService.send` — should publish a null badge when a streamer sends a message in another channel

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [경계] `ChatService.send` — should publish a null badge when a streamer sends a message in another channel | `backend/src/main/java/com/livestream/chat/ChatService.java:23` | #65 |

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 자기 채널에서 보내면 모든 연결이 `STREAMER`로 받는다 | 테스트 | 연결 시 채널 주인을 저장하는지 확인한다. 주인이 보낸 동일 프레임에 배지가 포함되어 발신 연결, 같은 서버의 다른 연결, 다른 서버의 익명 연결까지 도착하는지 확인한다. 두 화면은 같은 WebSocket 경로를 쓴다(AC 3·4). |
| 2. 남의 채널에서 보내면 `badge: null`이다 | 테스트 | 자기 채널도 보유한 스트리머가 다른 채널에서 보낸 프레임의 `badge` 필드가 JSON `null`인지 확인한다. |
| 3. 채널 페이지에서 시청자가 보내면 스튜디오 채팅 칸에 보인다 | 테스트 | 채널 페이지 채팅 폼에서 보내고, WebSocket 경계에서 같은 채널에 전달된 메시지가 스튜디오 채팅 칸에 표시되는지 확인한다. |
| 4. 스튜디오에서 보내면 채널 페이지 채팅에 스트리머 표시와 함께 보인다 | 테스트 | 스튜디오 채팅 폼의 입력을 실제 훅이 같은 채널로 보내고, 채널 페이지에서 반환 메시지와 배지가 함께 표시되는지 확인한다. 서버가 배지를 붙이는 과정은 AC 1로 확인한다. |
| 5. 스트리머 표시는 `STREAMER` 메시지의 닉네임 옆에만 보인다 | 테스트 | 배지가 있는 메시지와 일반 메시지를 함께 전달하고, 표시가 있는 행에서 닉네임 옆에 뜨는지와 일반 메시지 행에서는 표시가 없는지 확인한다. |

**커버리지** AC 5개 / 시나리오 6개 / 미커버 0개 / 테스트 아닌 확인 0개

## Red 기록

- 백엔드 채팅 테스트는 23개 중 2개가 실패했다. 연결 속성에 채널 주인 ID가 없었고, 주인의 메시지를 받은 세 연결에서 `STREAMER`를 기대했으나 모두 `null`이었다.
- 백엔드 전체 실행은 619개 중 3개가 실패했다. 위의 2개 외에 `NginxChannelCacheTest`의 캐시 만료 테스트에서 Spring 호출 횟수 `2`를 기대했으나 `1`이었다.
- 프론트엔드 전체 테스트는 191개 중 3개가 실패했다. 채널 채팅에 스트리머 표시가 없었고, 스튜디오에는 수신한 메시지와 채팅 입력란이 없었다.
- 통합 테스트는 컨테이너 기동 비용을 줄이기 위해 파일 단위로 실행했다. 시나리오와 추가 테스트 이름이 6개씩 일치했다.

### 기존 구현으로 통과

- `should publish a null badge when a streamer sends a message in another channel` — `backend/src/main/java/com/livestream/chat/ChatService.java:23`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음

## Green 검증

- 백엔드는 JDK 21과 Docker를 사용한 `gradlew build`에서 619개가 모두 통과했다. Red에서 실패했던 기존 Nginx 캐시 테스트도 통과했다.
- 프론트엔드 Vitest 191개, 린트, 타입 검사 및 프로덕션 빌드가 통과했다. 하네스에 커버리지 측정 명령은 설정되어 있지 않다.
