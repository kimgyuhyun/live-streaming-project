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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-01)

### AC 1 — 자기 채널에서 보낸 메시지의 `STREAMER` 배지를 같은 방의 모든 연결이 받는다

✅ 충족

- 테스트 — `should store the channel owner on the connection after one channel lookup` (`backend/src/test/java/com/livestream/chat/ChatHandshakeInterceptorTest.java:67`), `should broadcast the streamer badge to all room connections when the channel owner sends a message` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:332`)
- 구현 — `ChatHandshakeInterceptor.beforeHandshake` (`backend/src/main/java/com/livestream/chat/ChatHandshakeInterceptor.java:39`), `ChatWebSocketHandler.handleTextMessage`의 주인 비교와 `onMessage`의 방 전달 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:86`, `backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:112`), Redis 발행 (`backend/src/main/java/com/livestream/chat/ChatService.java:24`)
- 근거 — 연결 테스트는 채널을 한 번 조회해 주인 ID를 저장하는지 본다. 통합 테스트는 실제 핸드셰이크 코드가 채운 속성으로 보낸 메시지를 발신 연결, 같은 서버의 로그인 시청자, 다른 서버의 익명 시청자에서 받아 각각 `STREAMER`인지 확인한다. 채널 페이지와 스튜디오는 모두 같은 채널 ID를 넘기고 `useChat`의 동일한 접속 경로를 쓴다.

### AC 2 — 스트리머가 다른 채널에서 보내면 `badge: null`이 전달된다

✅ 충족

- 테스트 — `should publish a null badge when a streamer sends a message in another channel` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:349`)
- 구현 — 채널 주인과 발신 회원 ID 비교 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:86`), 기본 배지 `cjson.null` 직렬화 (`backend/src/main/java/com/livestream/chat/ChatService.java:24`)
- 근거 — 발신 회원의 채널과 별도 회원의 채널을 만들고, 후자의 핸드셰이크를 거쳐 보낸 메시지를 검사한다. `path("badge").isNull()`은 파싱한 수신 프레임에 실제 JSON null 필드가 있어야 통과한다. 필드가 없거나 문자열 `"null"`이면 실패한다. Red에서 기존 동작으로 통과한 테스트이며 Green에서도 실제 전달값을 검사한다.

### AC 3 — 채널 페이지에서 보낸 시청자 메시지가 스튜디오 채팅에 보인다

✅ 충족

- 테스트 — `should display a viewer message from the channel page in the studio chat` (`frontend/src/pages/StudioBroadcastPage.test.tsx:154`)
- 구현 — 채널 페이지의 채널 ID 전달 (`frontend/src/pages/ChannelPage.tsx:82`), 내 채널 조회와 ID 전달 (`frontend/src/pages/StudioBroadcastPage.tsx:36`, `frontend/src/pages/StudioBroadcastPage.tsx:80`), 스튜디오 수신·렌더링 (`frontend/src/pages/StudioBroadcastPage.tsx:339`, `frontend/src/pages/StudioBroadcastPage.tsx:362`)
- 근거 — 채널 페이지용 실제 채팅 폼을 제출하고 스튜디오 영역에서 입력한 문장과 같은 텍스트를 찾는다. WebSocket 대역은 같은 URL의 연결에만 프레임을 전달하며, 수신 파싱과 렌더링은 실제 코드가 수행한다.

### AC 4 — 스튜디오에서 보낸 메시지가 채널 페이지에 스트리머 표시와 함께 보인다

✅ 충족

- 테스트 — `should display a studio message with the streamer badge in the channel chat` (`frontend/src/pages/StudioBroadcastPage.test.tsx:167`)
- 구현 — 스튜디오 폼 전송 (`frontend/src/pages/StudioBroadcastPage.tsx:348`), 훅의 수신 배지 반영 (`frontend/src/components/useChat.ts:40`), 채널 페이지의 작성자 표시 (`frontend/src/components/ChatPanel.tsx:58`)
- 근거 — 스튜디오 폼을 제출한 뒤 채널 채팅에서 같은 메시지의 행에 배지가 있는지 확인한다. 대역은 서버 프레임을 재현하며 서버의 배지 계산과 전달은 AC 1의 백엔드 통합 테스트로 확인한다.

### AC 5 — 스트리머 배지는 해당 메시지의 닉네임 옆에만 보인다

✅ 충족

- 테스트 — `should show the streamer badge beside only the nickname of the marked message in a mixed chat list` (`frontend/src/components/ChatPanel.test.tsx:126`)
- 구현 — 공통 작성자 표시 (`frontend/src/components/ChatAuthor.tsx:4`), 채널과 스튜디오 채팅의 적용 (`frontend/src/components/ChatPanel.tsx:58`, `frontend/src/pages/StudioBroadcastPage.tsx:364`)
- 근거 — 같은 목록에 `STREAMER`와 null 배지 프레임을 넣는다. 스트리머 행에서 닉네임 바로 다음 요소가 표시인지 확인하고, 일반 메시지 행에서는 표시가 없음을 단언한다.

### 요약

AC 5개 중 ✅ 5 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음

### 가짜 테스트 목록

없음

### 실행한 명령 목록

1. `Get-Content .claude/harness.json -TotalCount 6`, `Get-Content docs/result/scenarios/issue-67.md`, `git log -1 --oneline`으로 시나리오 경로, Red 기록, Green 커밋 `e356e98`을 확인했다.
2. `gh issue view 67 --json number,body`로 AC 원문 5개를 확인했다.
3. `rg -n`과 `rg -n -C`로 시나리오 이름, 연결 속성, 서버 배지 처리, 두 화면의 훅 호출, 폼 제출 및 렌더링 단언을 확인했다.
4. `node C:/tdd-harness/scripts/check-scenarios.mjs 67 'main...feat/chat/issue-67'`에서 추가 테스트와 시나리오 이름 6개가 일치했다.
5. `rg -n`으로 Green JUnit XML에서 백엔드 신규 테스트 3개의 실행 기록을 확인했다.

## 리팩토링 점검

메시지 전송과 수신은 두 화면에서 `useChat`을 사용하고, 작성자와 배지 표시에는 `ChatAuthor`를 사용한다. 이번 변경 파일을 대상으로 중복, 책임, 이름, 복잡도, 프로젝트 컨벤션을 점검했다. 추가 리팩토링 대상은 없었다.

## 보안 점검

- JDK 21의 `gradlew compileJava compileTestJava`와 프론트엔드 `tsc -b`를 통과했다. `npm audit --json` 결과는 0건이다.
- 배지 값은 서버가 연결에 저장한 채널 주인 ID와 인증된 회원 ID로 계산한다. 세션 확인과 방송 상태 확인을 거친 뒤 Redis로 발행하고, 프론트엔드는 수신 값이 `STREAMER`일 때 표시한다.
- 변경분에서 환경 변수 파일, 비밀값, 개인정보 로깅, 의존성 변경이 발견되지 않았다. 즉시 수정 또는 권장 수정 항목은 없다.
