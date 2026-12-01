# 이슈 #68 — 연결이 끊겨도 다시 붙고, 느린 연결·과한 연결은 그 연결만 끊긴다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/68
> PRD: `docs/result/prd/chat.md`
> 담당: 미지정
> 상태: 시나리오 승인

## 시그니처

### 관련 ADR

채팅 PRD C1의 WebSocket(양방향 채팅 연결) 송수신 한도, C2의 Redis Pub/Sub(채팅방별 메시지 발행·구독), C3의 로그인 및 도배 제한을 따른다.

`GET /ws/chat?channelId={채널ID}`는 공용 nginx의 `/ws`를 거친다. nginx는 신뢰하는 edge 대역이 전달한 `X-Forwarded-For`로 복원한 클라이언트 IP(`$binary_remote_addr`)를 집계한다. `limit_conn`(키별 동시 연결 수 제한)의 공유 영역에서 뒤쪽 Spring 두 대의 연결을 합산해 IP당 최대 10개를 허용한다.

### 타입

```java
// com.livestream.chat.ChatWebSocketHandler
public void afterConnectionEstablished(WebSocketSession session);
protected void handleTextMessage(WebSocketSession session, TextMessage message);
public void onMessage(Message message, byte[] pattern);
```

연결마다 `ConcurrentWebSocketSessionDecorator`(같은 소켓으로 쓰기를 직렬화하고 대기량을 제한하는 Spring 래퍼)를 사용한다. 대기량 한도는 256 KiB이고 송신 시간 한도는 5초다. 같은 방의 다른 연결은 계속 메시지를 받는다. UTF-8 기준 4,096바이트 이하의 수신 메시지는 기존 형식·길이·권한 검사를 거친다.

### 에러 케이스

| 상황 | 결과 |
| --- | --- |
| 같은 IP에서 10개가 이미 열려 있음 | nginx가 새 연결 요청에 HTTP `429`를 반환한다. 기존 연결은 계속 메시지를 받는다. |
| 보낼 메시지가 256 KiB를 초과해 쌓이거나 송신이 5초를 넘음 | 해당 세션을 닫는다. |
| 받은 메시지의 UTF-8 크기가 4,096바이트를 넘음 | 해당 세션을 `1009`(메시지 크기 초과)로 닫는다. |

### 컴포넌트 Props

```ts
function useChat(channelId: number): {
  messages: ChatMessage[]
  send(text: string): void
  loginRequired: boolean
  reconnecting: boolean
}

interface ChatPanelProps {
  channelId: number
  live: boolean
  onClose: () => void
}
```

`useChat`은 소켓이 닫히면 `reconnecting`을 켠다. 1·2·4·8·16·30·30초의 기본 간격에 매번 0~1초의 지터(재시도를 분산하는 무작위 지연)를 더한다. 소켓이 열리면 안내를 끄고 다음 끊김의 첫 기본 간격을 1초로 되돌린다. 채널 이동이나 컴포넌트 제거 시 해당 소켓과 예약된 재시도를 정리한다.

채널 페이지의 `ChatPanel`과 스튜디오의 `StudioChat`은 제목 아래에 “다시 연결하는 중…”을 표시한다. 각 화면은 `useChat`의 상태를 사용한다. 재연결과 `LOGIN_REQUIRED`(읽기 전용 전환), `RATE_LIMITED`(도배 제한 안내)는 각각의 상태를 사용한다. 끊긴 동안 놓친 메시지의 복원은 확정 사양의 범위 밖이다.

## 테스트 시나리오

### 정상

- [x] [정상] `nginx /ws` — should accept a connection from a different client IP while the first IP is at its limit
- [x] [정상] `nginx /ws` — should accept a replacement connection after one of the ten connections closes
- [x] [정상] `ChatPanel` — should show the reconnecting notice after the server closes the socket and hide it after the next socket opens
- [x] [정상] `StudioChat` — should show the reconnecting notice in studio chat until the replacement socket opens
- [x] [정상] `useChat` — should restart at the first retry delay when a reconnected socket closes
- [x] [정상] `ChatPanel` — should stay read only and receive messages after reconnecting following LOGIN_REQUIRED
- [x] [정상] `ChatPanel` — should display RATE_LIMITED and keep the input enabled on the reconnected socket

### 경계

- [x] [경계] `nginx /ws` — should return 429 for the eleventh connection and keep all ten receiving across both Spring instances
- [x] [경계] `nginx /ws` — should accept only one of two concurrent handshakes when the same IP has nine open connections
- [x] [경계] `ChatWebSocketHandler.onMessage` — should keep healthy connections receiving while only the slow connection closes above 256 KiB queued
- [x] [경계] `ChatWebSocketHandler.afterConnectionEstablished` — should set a five second write deadline for a native chat connection
- [x] [경계] `ChatWebSocketHandler.handleTextMessage` — should process valid text messages at 4095 and 4096 UTF-8 bytes
- [x] [경계] `useChat` — should make the first retry after one second plus the chosen jitter when a socket closes
- [x] [경계] `useChat` — should double failed retry delays up to a thirty second base and add fresh jitter each time

### 예외

- [x] [예외] `ChatWebSocketHandler.onMessage` — should keep healthy connections receiving when a single slow write times out
- [x] [예외] `ChatWebSocketHandler.handleTextMessage` — should close only the sending connection with 1009 when its UTF-8 message exceeds 4096 bytes
- [x] [예외] `useChat` — should cancel a pending retry when the channel changes or the hook unmounts

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 |
| --- | --- |
| [경계] `ChatWebSocketHandler.handleTextMessage` — should process valid text messages at 4095 and 4096 UTF-8 bytes | `ChatWebSocketHandler.java`의 기존 JSON·글자 수 검사와 서비스 호출. Red에서 기존 동작을 확인했고 사용자가 회귀 테스트로 유지하기로 승인했다. |

#65의 읽기 전용과 #66의 도배 안내는 이미 동작하며 이번 테스트에는 재연결 이후라는 새 조건이 있다. 각각의 기존 테스트도 회귀 확인에 포함한다.

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. IP A의 첫 10개 유지, 11번째 요청은 `429` | 테스트 | `nginx /ws`에 실제 WebSocket 핸드셰이크(연결을 여는 HTTP 요청)를 보낸다. 저장소 nginx 설정과 신뢰 edge 대역을 Testcontainers로 재현한다. 독립 Spring WebSocket 인스턴스 두 대 중 어디에 연결됐는지 응답 또는 수신 메시지의 인스턴스 식별값으로 확인한다. 같은 복원 IP로 9개와 10개가 각각 열리는지 확인하고, 11번째가 `429`를 받은 뒤 앞선 10개 모두 새 메시지를 받는지 단언한다. IP B의 추가 연결, 연결 종료 후 자리 반환, 9개 상태에서 동시에 두 요청 중 하나만 통과하는 경우를 별도로 확인한다. |
| 2. 같은 방에서 대기량이 256 KiB를 초과한 느린 연결만 닫히고 정상 연결은 이후에도 수신 | 테스트 | 첫 송신을 잠시 붙잡는 테스트 세션과 정상 세션을 쓴다. 느린 연결의 대기량이 262,143·262,144바이트에서 연결이 유지되고 262,145바이트에서 닫히는지 확인한다. 정상 세션은 느린 쓰기가 풀리기 전과 한도 위반 이후에 각각 새 메시지를 받아야 한다. |
| 3. 받은 메시지가 4 KiB를 넘으면 해당 연결 종료 | 테스트 | UTF-8 실제 바이트로 4,095·4,096바이트의 유효 JSON은 처리되고 4,097바이트는 `1009`로 닫히는지 본다. 한글 등 멀티바이트 문자를 사용해 문자 수와 바이트 수를 구분한다. 같은 방의 정상 세션이 이후 메시지를 받는지도 확인한다. |
| 4. 서버가 연결을 닫으면 안내가 보이고 1~2초 뒤 첫 재시도 | 테스트 | `ChatPanel`에서 실제 `useChat`을 사용한다. 서버 닫힘 이벤트 직후 안내 표시를 확인한다. `useChat`의 가짜 시계와 난수로 첫 재시도 직전에는 새 소켓이 없고 예정 시각에 열기를 시도하는지 확인한다. 지터 0과 1초 미만 상단을 사용한다. 난수 입력의 정확히 1.0은 브라우저 `Math.random()`의 반환 범위에 없다. |
| 5. 계속 실패하면 재시도 기본 간격이 2·4·8·16·30·30초이고 매번 0~1초 지터 추가 | 테스트 | 소켓별 닫힘 이벤트와 가짜 시계로 매 회 지터를 바꾼다. 각 예정 시각 바로 전과 예정 시각에 시도 횟수를 확인한다. 30초 상한 직전의 자연스러운 두 배 간격은 16초이고 다음 32초가 30초로 제한된다. |
| 6. 다시 열리면 안내 해제, 다음 끊김의 첫 간격을 1~2초로 초기화 | 테스트 | 한 번 이상 재시도에 실패한 뒤 소켓을 열어 안내 해제를 확인한다. 새 소켓이 다시 닫히면 첫 기본 지연 1초와 새 지터로 재시도하는지 확인한다. |

### 이슈 본문과 사용자 요청의 추가 검증

- **단독 송신도 5초에 제한한다.** Spring 6.2.19의 decorator는 진행 중인 송신과 새 송신이 경합할 때 시간과 대기량을 검사한다. 자체 타이머가 없다. 실제 Spring 송신이 사용하는 Tomcat의 동기 쓰기 기본 한도는 20초이므로 채팅 세션의 실제 쓰기 한도도 5,000ms로 맞춘다. 설정값은 테스트로 확인하고, 단독 쓰기 타임아웃을 재현하는 제어된 세션에서 그 연결만 닫히고 정상 연결에는 메시지가 전달되는지 확인한다. 운영망에서 4,999·5,000·5,001ms의 소켓 쓰기를 맞추는 검증은 생략한다. 5,000ms 설정값과 타임아웃 처리 결과를 각 테스트에서 확인한다.
- **#65·#66 회귀.** 다시 열린 소켓에서 읽기 전용 화면이 메시지를 받고 입력칸은 숨겨진 상태인지 본다. 별도 테스트에서 로그인한 화면이 새 소켓으로부터 `RATE_LIMITED`를 받으면 안내가 보이고 입력이 활성인지 본다. 기존 백엔드 회귀 테스트로 발신자만 도배 안내를 받는 것도 확인한다.
- **화면 정리.** 채널이 바뀌거나 화면을 떠났을 때 예약된 소켓이 열리지 않는지 확인한다.
- **스튜디오 안내.** 시그니처 승인에서 채널과 스튜디오 모두의 안내를 확정했다. 스튜디오는 별도 `StudioChat`을 쓰므로, 닫힘 후 그 화면에도 안내가 보이고 새 소켓이 열리면 사라지는 시나리오를 추가했다.

**커버리지** — AC 6개 / 시나리오 17개 / 미커버 0개 / 자동 테스트 외 별도 측정 0개

## Red 기록

### 기존 구현으로 통과

- `should process valid text messages at 4095 and 4096 UTF-8 bytes` — 기존 JSON·글자 수 검사를 거쳐 서비스로 전달한다. 두 크기를 각각 확인한 재실행에서도 통과했고, 사용자 승인으로 기존 동작 회귀 테스트에 포함했다.

### 선언했지만 실패 (일반 Red로 처리)

없음.

### Red에서 고친 테스트

- `should process valid text messages at 4095 and 4096 UTF-8 bytes` — 두 입력의 실제 바이트 크기를 확인하고 각각의 서비스 호출을 따로 검증하도록 보강했다. JUnit 결과는 테스트 2개, 실패 0개였다.
- nginx 통합 테스트 — 시험용 Tomcat의 기본 서블릿 매핑을 추가하고 종료 후 파괴하도록 정리 순서를 고쳤다. 이후 두 Spring 인스턴스에서 정상 핸드셰이크와 텍스트 응답을 확인했고 연결 한도 단언에서 실패했다.

### 확인한 실패

- `useChat`의 새 테스트 4개는 예정 시각에 두 번째 소켓이 생성되지 않아 실패했다. `ChatPanel`의 새 테스트 3개는 안내가 없거나 두 번째 소켓이 생성되지 않아 실패했다. 프론트 전체에서 264개 중 이 7개만 실패했다.
- `ChatWebSocketHandler`의 새 실패 테스트 4개를 메서드별로 실행했다. `1009` 종료 누락, Tomcat 5초 한도 미설정, 256 KiB 초과 예외 전파, 느린 쓰기 중 정상 연결 전달 지연을 각각 확인했다.
- `NginxChatConnectionLimitTest`는 컨테이너를 사용하므로 파일 단위로 실행했다. 세 테스트에서 `429` 대신 `101`이 왔고, 마지막 자리 경합에서 실제 `[101, 101]`, 기대 `[101, 429]`였다.
- 백엔드 전체 773개 중 이번 이슈에서 추가한 실패 테스트 8개만 실패했다. 사용자 승인으로 기존 동작으로 분류한 수신 경계 테스트는 통과했다.
- 하네스 대조 결과 시나리오 16개와 추가한 테스트 16개가 일치했다. 새 stub은 필요하지 않았다.
- 스튜디오 안내 시나리오를 추가했다. 안내 구현 전에는 닫힘 이벤트 뒤 접근 가능한 `status`가 없어 실패했다. 추가 Red 커밋은 `2bc2c1c`다.

## Green 기록

- 공용 nginx와 서로 다른 Spring WebSocket 업스트림 두 곳을 연결한 테스트 4개가 통과했다. 기존 10개는 계속 메시지를 받았고 11번째만 `429`였다. 다른 IP, 자리 반환, 마지막 자리 경합도 확인했다.
- Spring 채팅 처리기 단위 테스트 6개가 통과했다. 세션별 대기 바이트와 실제 Tomcat 쓰기 시간을 제한하고, 느린 연결의 쓰기 중과 종료 뒤 정상 연결의 수신을 확인했다.
- 채널·스튜디오의 재연결 안내, 재시도 간격과 정리, #65 읽기 전용과 #66 도배 안내가 통과했다.
- 전체 백엔드 773개와 프론트 265개가 모두 통과했다. 하네스 대조 결과 시나리오 17개와 추가한 테스트 17개가 일치했다. 하네스 커버리지 명령은 미설정이다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-01). 구현자 이견은 아래 `### 구현자 이견`에 기록한다.

### AC 1 — 같은 IP의 11번째 연결은 429를 받고 앞의 10개는 유지된다

✅ 충족

- 테스트 `should return 429 for the eleventh connection and keep all ten receiving across both Spring instances` (`backend/src/test/java/com/livestream/chat/NginxChatConnectionLimitTest.java:246`), `should accept only one of two concurrent handshakes when the same IP has nine open connections` (같은 파일 `:284`).
- 구현 `infra/nginx/nginx.conf:11`, `:21`, `:26`, `:129`. 신뢰 대역에서 복원한 `$binary_remote_addr`를 공용 `/ws` 공유 영역에서 두 업스트림에 앞서 집계한다.
- 근거는 실제 nginx의 101·429 응답과 WebSocket 텍스트 응답이다. 처음 10개의 연결이 양쪽 업스트림에 분배됐음을 응답의 `api-1`·`api-2` 값으로 확인한다. 11번째가 거부된 다음 기존 연결 각각에서 새 응답을 받고 같은 업스트림을 확인한다. 9개가 열린 상태에서 두 요청을 동시에 보내면 결과가 `[101, 429]`다. 별도 테스트가 다른 복원 IP의 연결과 종료 후 자리 반환을 확인한다 (같은 테스트 파일 `:262`, `:273`).

### AC 2 — 256 KiB를 넘게 쌓인 느린 연결만 닫히고 나머지는 메시지를 받는다

✅ 충족

- 테스트 `should keep healthy connections receiving while only the slow connection closes above 256 KiB queued` (`backend/src/test/java/com/livestream/chat/ChatWebSocketHandlerTest.java:69`).
- 구현 `backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:133`, `:200`, `:204`, `:231`, `:262`. 연결별 대기열과 독립 송신 실행으로 전달을 분리하고, 임계값을 초과한 해당 대기열만 비워 해당 소켓을 닫는다.
- 근거는 같은 방의 첫 송신을 붙잡은 상태에서 262,143·262,144바이트까지 느린 소켓이 닫히지 않고 정상 소켓이 메시지를 받는지, 다음 1바이트에 느린 소켓만 닫히며 정상 소켓은 이후 메시지도 받는지 직접 단언하는 것이다. 5초 조건은 실제 Tomcat 설정값 5,000ms와 제어된 쓰기 타임아웃 중·이후의 정상 전달을 별도 검증한다 (같은 테스트 파일 `:43`, `:107`, 구현 파일 `:53`).

### AC 3 — 4 KiB를 초과하는 수신 메시지는 그 연결만 닫는다

✅ 충족

- 테스트 `should process valid text messages at 4095 and 4096 UTF-8 bytes` (`backend/src/test/java/com/livestream/chat/ChatWebSocketHandlerTest.java:143`), `should close only the sending connection with 1009 when its UTF-8 message exceeds 4096 bytes` (같은 파일 `:166`).
- 구현 `backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:34`, `:53`, `:71`.
- 근거는 한글을 포함한 유효 JSON의 실제 크기를 확인한 후 4,095·4,096바이트에서는 서비스 호출과 연결 유지를, 4,097바이트에서는 발신자만 `1009`로 종료되고 서비스 호출 없이 정상 연결에는 이후 메시지가 전달되는 것을 단언하는 것이다. 처리기는 인증·파싱 진입 전에 UTF-8 페이로드 길이를 검사한다.

### AC 4 — 채널 페이지에서 소켓이 닫히면 안내가 보이고 1~2초 뒤 첫 재시도를 한다

✅ 충족

- 테스트 `should show the reconnecting notice after the server closes the socket and hide it after the next socket opens` (`frontend/src/components/ChatPanel.test.tsx:234`), `should make the first retry after one second plus the chosen jitter when a socket closes` (`frontend/src/components/useChat.test.ts:90`).
- 구현 `frontend/src/components/useChat.ts:40`, `frontend/src/components/ChatPanel.tsx:55`, `frontend/src/pages/ChannelPage.tsx:90`.
- 근거는 상위 채팅 컴포넌트가 실제 훅에서 닫힘을 받아 `status`를 표시하는 검증과, 시계를 1,000·1,999ms로 맞춰 각각 예정 시각 1ms 전에는 새 소켓이 없고 예정 시각에 실제 새 소켓 객체가 생성되는 검증이다. `Math.random()`의 상한 1.0은 반환 범위 밖이므로 2,000ms 바로 전을 본다. 스튜디오도 별도 실제 훅 경로의 안내 표시·해제를 검증한다 (`frontend/src/pages/StudioBroadcastPage.test.tsx:242`, `frontend/src/pages/StudioBroadcastPage.tsx:369`).

### AC 5 — 재연결 실패가 계속되면 2·4·8·16·30·30초에 각각 새 지터를 적용한다

✅ 충족

- 테스트 `should double failed retry delays up to a thirty second base and add fresh jitter each time` (`frontend/src/components/useChat.test.ts:106`).
- 구현 `frontend/src/components/useChat.ts:40`. 닫힘 이벤트마다 현재 기본 지연에 새 난수를 더한 뒤 다음 기본 지연을 두 배 또는 최대 30,000ms로 정한다.
- 근거는 각 실패 사이에 `open` 없이 해당 시도 소켓을 닫고, 예정 시각 직전과 예정 시각의 소켓 개수를 매번 단언하는 것이다. 첫 30초 상한 시도와 그 이후 시도에 다른 지터를 사용하므로 30초가 지속되고 매번 지터가 다시 계산되는 것을 함께 확인한다.

### AC 6 — 재연결 성공 시 안내가 사라지고 다음 끊김은 1~2초부터 다시 시작한다

✅ 충족

- 테스트 `should show the reconnecting notice after the server closes the socket and hide it after the next socket opens` (`frontend/src/components/ChatPanel.test.tsx:234`), `should restart at the first retry delay when a reconnected socket closes` (`frontend/src/components/useChat.test.ts:123`).
- 구현 `frontend/src/components/useChat.ts:34`, `frontend/src/components/ChatPanel.tsx:55`.
- 근거는 소켓이 열린 직후 안내 부재를 확인하고, 이미 2초대로 밀린 재시도에서 소켓을 열었다가 새로 닫으면 1,249ms에는 열리지 않고 1,250ms에 다시 연결을 시도하는 것을 단언하는 것이다. #65·#66 회귀는 새 소켓에서 메시지를 받으면서 읽기 전용 상태를 유지하는지, 도배 안내를 보이면서 입력은 활성인지 확인한다 (`frontend/src/components/ChatPanel.test.tsx:244`, `:257`).

### 요약

AC 6개 중 ✅ 6 / ⚠️ 0 / ❌ 0. 추가 시나리오 제안과 가짜 테스트는 없다. 변이 검사는 요청 범위에 없어 생략했다.

### 실행한 명령 목록

1. `gh issue view 68`으로 열린 이슈의 AC 6개와 5초 송신 제한을 확인했다.
2. `Get-Content -Raw -Encoding UTF8 .claude/harness.json`, `rg -n`으로 #68 시나리오, nginx 설정, Java·TypeScript 구현 및 테스트 위치를 확인했다. `git status --short --branch`와 `git rev-parse --short HEAD`로 Green 커밋 `0f10b69`를 확인했다.
3. `Get-Content -Encoding UTF8`로 nginx 시험의 두 Spring WebSocket 어댑터와 독립 업스트림 단언, 채팅 처리기의 큐·송신·종료 로직, React 재연결 및 #65·#66 회귀 단언을 읽었다.
4. `node C:/tdd-harness/scripts/check-scenarios.mjs 68 main`에서 시나리오 17개와 테스트 17개가 일치했다. `rg`로 Green 실행의 Gradle XML을 읽어 nginx 연결 테스트 4개와 채팅 처리기 대상 테스트 6개에서 실패·오류·건너뜀 0건을 확인했다. 이 검증에서는 Gradle을 별도로 재실행하지 않았다.
5. `npm.cmd exec -- vitest run useChat.test.ts ChatPanel.test.tsx StudioBroadcastPage.test.tsx`를 재실행해 대상 3개 파일의 30개 테스트가 모두 통과했다.

## 보안 점검

| 분류 | 결과 |
| --- | --- |
| 즉시 수정 | 없음. Gradle `compileJava compileTestJava`와 프론트 `tsc -b`가 통과했다. 프론트 `npm audit`은 취약점 0건을 보고했다. |
| 권장 수정 | 없음. 변경한 소스에서 비밀값 패턴, 브라우저 공개 환경변수 접두사, 새 로깅을 확인했고 후보 0건이었다. 브랜치 변경 경로에 `.env`가 없다. |
| 무시 가능 | 없음. |

nginx는 기존 신뢰 대역에서 복원한 IP를 제한 키로 사용한다. Spring의 WebSocket 연결 출처 허용 목록은 기존 설정을 따르며, 수신 크기는 채팅 처리 전에 제한한다. 송신 제한 위반은 해당 연결에서 처리하고 예외 세부 내용은 브라우저에 보내지 않는다.

샌드박스에서 npm 레지스트리 DNS 조회가 실패해 샌드박스 밖에서 의존성 감사를 재실행했다. 위 결과는 프로젝트에 설정된 프론트 감사 범위다.
