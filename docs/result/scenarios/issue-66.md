# 이슈 #66 — 한 회원이 도배하면 넘친 메시지만 막힌다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/66
> PRD: `docs/result/prd/chat.md`
> 담당: 미지정
> 상태: 시나리오 승인

## 시그니처

### 관련 ADR

채팅 PRD C3에 따라 기존 전송 Lua 스크립트에서 세션·방송·닉네임을 확인한 뒤, Redis `TIME`의 밀리초를 기준으로 도배 제한을 판단한다. `chat:rate:{회원ID}` 정렬 집합(점수 순서로 원소를 저장하는 Redis 자료구조)에 채팅방을 합산한다. 정확히 5,000ms 전의 기록까지 세고 5,001ms 이상 지난 기록은 제외한다. 전송별 고유 ID로 같은 밀리초의 메시지도 각각 세고, 허용된 전송만 기록·발행한다. 키는 마지막 허용 전송부터 10초 뒤 만료한다.

### 타입

```java
// com.livestream.chat.ChatService
ChatSendResult send(long channelId, long memberId, String sessionId, String text, boolean streamer);

enum ChatSendResult {
    SENT, LOGIN_REQUIRED, BROADCAST_ENDED, RATE_LIMITED
}

// com.livestream.chat.ChatWebSocketHandler
void handleTextMessage(WebSocketSession session, TextMessage message);
```

### 에러 케이스

| 상황 | 오류 프레임 | 전달 |
| --- | --- | --- |
| 회원이 직전 5초 안에 이미 5개를 보냄 | `ERROR` · `RATE_LIMITED` · `잠시 후 다시 보내 주세요` | 해당 발신 연결에만 보낸다. 연결은 유지되고 채팅방에 메시지를 발행하지 않는다. |

### 컴포넌트 Props

`useChat(channelId: number)`의 `ChatMessage.code`에 `'RATE_LIMITED'`를 추가한다. `ChatPanel({ channelId, live, onClose }: ChatPanelProps)`의 기존 안내 행에 서버 문구를 표시한다.

## 테스트 시나리오

### 정상

- [x] [정상] `ChatService.send` — should deliver another member's message when one member has reached the rate limit
- [x] [정상] `ChatPanel` — should show the rate limit message in the sending connection's chat list and keep the input enabled

### 경계

- [x] [경계] `ChatWebSocketHandler.handleTextMessage` — should deliver the first five messages sent within four seconds
- [x] [경계] `ChatService.send` — should deliver at 5.1 seconds when the first message is at zero and the fifth is at four seconds
- [x] [경계] `ChatService.send` — should reject at 5.1 seconds when five messages were sent between 4.0 and 4.9 seconds
- [x] [경계] `ChatWebSocketHandler.handleTextMessage` — should deliver exactly five of ten concurrent messages from the same member across two servers
- [x] [경계] `ChatService.send` — should set a ten-second expiry for the member's rate key after an accepted send

### 예외

- [x] [예외] `ChatWebSocketHandler.handleTextMessage` — should send RATE_LIMITED only to the sending connection and not deliver the sixth message within five seconds
- [x] [예외] `ChatService.send` — should reject the sixth message after the same member sends three in one channel and two in another
- [x] [예외] `ChatService.send` — should leave the accepted message count unchanged when a send is rate limited

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 | 구현 위치 |
| --- | --- |
| [정상] `ChatPanel` — should show the rate limit message in the sending connection's chat list and keep the input enabled | `frontend/src/components/useChat.ts:30`에서 해당 소켓의 `ERROR`를 목록에 넣고, `LOGIN_REQUIRED`만 읽기 전용으로 바꾼다. `frontend/src/components/ChatPanel.tsx:64`에서 안내 행을 표시한다. `frontend/src/pages/ChannelPage.tsx:90`에서 `ChatPanel`을 사용한다. |
| [경계] `ChatWebSocketHandler.handleTextMessage` — should deliver the first five messages sent within four seconds | `backend/src/main/java/com/livestream/chat/ChatService.java:18`의 전송 스크립트가 유효한 메시지를 발행하고, `backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:111`에서 수신 연결에 전달한다. |

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오와 근거 |
| --- | --- | --- |
| 1. 4초 동안 5개를 보낸 뒤 6번째는 발신 연결에만 `RATE_LIMITED`이고 전달되지 않는다 | 테스트 | 첫 5개 전달 여부와 6번째의 정확한 오류 프레임을 확인한다. 다른 연결에는 오류가 없고 어느 연결에도 6번째 `CHAT`이 전달되지 않아야 한다. 7번째는 같은 상한을 넘으며, AC 5에서 여섯 번째 이후 거절까지 확인한다. |
| 2. 첫 메시지가 0초, 다섯 번째가 4초일 때 5.1초에 보낸 메시지는 전달된다 | 테스트 | Redis에 저장된 전송 시각을 기준으로 경과한 첫 기록만 집계에서 빠지는 상황을 확인한다. 정확히 5,000ms는 실제 Redis 시각에 실행을 맞추기 어려워 판정식 검토로 확인하며, 경계 앞뒤는 AC 2·3에서 확인한다. |
| 3. 4.0~4.9초에 5개를 보냈다면 5.1초에도 막힌다 | 테스트 | 고정 시간 구간의 경계를 지났어도 직전 5초에 5개가 남아 있는 상황을 확인한다. |
| 4. 같은 회원이 채널 1에서 3개, 채널 2에서 2개를 보내면 어느 채널이든 6번째를 막는다 | 테스트 | 두 채널에서 3개와 2개가 전달된 뒤, 동일한 준비 상태에서 6번째를 보내는 채널을 바꿔 두 경우를 확인한다. |
| 5. 같은 회원이 서버 두 대를 통틀어 10개를 동시에 보내면 정확히 5개만 전달된다 | 테스트 · 방어 적용 후 | 실제 Redis를 공유하는 애플리케이션 인스턴스 두 개에서 수신자가 `CHAT`을 정확히 5개 받고 나머지 5개에는 발신 연결로만 `RATE_LIMITED`가 오는지 확인한다. 이 시나리오는 방어 구현 후에만 실행한다. |
| 6. 회원 A가 막힌 상태에서도 회원 B의 메시지는 전달된다 | 테스트 | 같은 채널에서 A의 한도가 찼을 때 B가 보낸 메시지의 전달을 확인한다. |
| 7. 채널 페이지 채팅 목록에 발신자만 안내를 본다 | 테스트 | `ChatPanel`에서 실제 `useChat`을 거쳐 발신 소켓이 받은 문구가 목록에 보이고 입력이 활성 상태인지 확인한다. 발신 연결에만 오류가 오는 조건은 AC 1의 백엔드 통합 테스트에서 확인한다. |

10초 만료와 거부 메시지의 미기록은 #66 본문에 명시된 동작이므로 각각 확인한다. 방어 적용 전 실측과 해당 수치의 PR 기재는 승인된 범위에서 제외했다.

**커버리지:** AC 7개 / 시나리오 10개 / 미커버 0개 / 방어 적용 후에만 실행하는 시나리오 1개

## Red 기록

- 범위를 격리한 핸들러 테스트는 서비스가 `RATE_LIMITED`를 반환할 때 발신자에게 오류 프레임이 가는지 확인했다. `WantedButNotInvoked`로 실패했다. 발신자 `sendMessage` 호출이 없었다.
- 백엔드 전체 테스트 666개 중 664개가 통과했다. 실패한 두 테스트는 위 핸들러 테스트와 기존 `NginxChannelCacheTest`의 만료 케이스다. 캐시 테스트는 Spring 호출 2회를 기대했고 실제로는 1회였다.
- 캐시 만료와 첫 5개 정상 전달만 골라 다시 실행한 결과 2개 모두 통과했다.
- 시나리오 대조는 10개 중 3개와 일치했다. Redis 제한 동작을 검증하는 나머지 7개는 방어 적용 후로 넘겼다. 테스트에만 있는 이름과 중복 개수 불일치는 0개다.
- 프런트 전체 테스트 226개와 TypeScript 빌드 검사가 통과했다.

### 기존 구현으로 통과

- `should show the rate limit message in the sending connection's chat list and keep the input enabled` — `frontend/src/components/ChatPanel.test.tsx:185`
- `should deliver the first five messages sent within four seconds` — `backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:606`

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음

## Green 기록

- `ZREMRANGEBYSCORE`의 상한을 `(현재 Redis 시각 − 5,000ms)`로 지정했다. 상한을 포함하지 않으므로 5,000ms 전 기록은 유지되고 5,001ms 이상 지난 기록은 제거된다. 5.1초 시나리오 두 개는 Redis 시각을 기준으로 만든 기록으로 확인한다.
- 두 서버를 나타내는 독립 Spring 애플리케이션 컨텍스트가 같은 Redis를 사용한다. 각 컨텍스트에서 제한이 활성화됐음을 먼저 확인했다. 같은 회원의 열 개 연결에서 동시에 보낸 결과, `CHAT` 5개가 전달됐고 나머지 5개에 대해 각각 발신 연결만 `RATE_LIMITED`를 받았다.
- 프런트엔드 226개가 통과했고, 하네스 대조는 시나리오와 테스트 이름 10개가 일치했다. 하네스 커버리지 명령은 설정되어 있지 않다.
- 지정된 JDK와 Docker로 실행한 백엔드 전체 673개 중 672개가 통과했다. #66 시나리오는 모두 통과했다. 유일한 실패는 Red 전체 실행에서도 실패한 `NginxChannelCacheTest`의 만료 케이스였다. Spring 호출 2회를 기대했고 실제로는 1회였다. 해당 테스트와 Nginx 설정의 `main` 대비 차이는 없다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-01). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

| AC | 판정 | 테스트와 구현 근거 |
| --- | --- | --- |
| 1. 4초 동안 5개를 보낸 뒤 6번째는 발신 연결에만 `RATE_LIMITED`가 오고 전달되지 않는다 | ✅ 충족 | `ChatWebSocketIntegrationTest.java:631`에서 4초 안에 보낸 첫 5개와 관찰자가 받은 5개를 대조한다. `ChatWebSocketIntegrationTest.java:818`은 Redis에 최근 허용 기록이 5개인 상태에서 실제 핸들러로 보내고, 지정 오류 문구와 발신·다른 동일 회원 연결·관찰자 큐를 각각 검증한다. `ChatWebSocketHandlerTest.java:27`은 오류 프레임을 격리 검증한다. `ChatService.java:31`의 거절 분기가 `ChatService.java:38`의 발행보다 앞서고 `ChatWebSocketHandler.java:91`은 발신 연결에만 오류를 보낸다. |
| 2. 첫 전송이 0초, 다섯 번째가 4초라면 5.1초의 전송을 허용한다 | ✅ 충족 | `ChatWebSocketIntegrationTest.java:749`는 실제 Redis 시각을 기준으로 기록을 준비한 뒤 전송 결과, 관찰자가 받은 메시지, 가장 오래된 원소 제거를 검증한다. 승인된 정확히 5,000ms 경계는 `ChatService.java:28`의 밀리초 계산과 `ChatService.java:30`의 제외 상한으로 확인했다. 5,000ms 기록은 보존되고 5,001ms 기록은 삭제된다. |
| 3. 4.0~4.9초에 5개를 보내면 5.1초에도 거절한다 | ✅ 충족 | `ChatWebSocketIntegrationTest.java:765`는 Redis 시각 기준으로 5개가 모두 직전 5초에 남는 기록을 준비하고 `RATE_LIMITED`를 확인한다. `ChatService.java:28`~`:31`은 전송마다 Redis의 현재 시각에서 5초를 빼므로 고정 구간 경계가 없다. |
| 4. 같은 회원이 한 채널에서 3개, 다른 채널에서 2개를 보낸 뒤 어느 채널로 보내도 6번째가 막힌다 | ✅ 충족 | `ChatWebSocketIntegrationTest.java:795`는 두 채널을 각각 거절 대상 채널로 삼고, 매번 먼저 전송한 5개의 `SENT`와 뒤따른 거절을 단언한다. `ChatService.java:92`는 채널 번호와 별개로 회원 번호만 제한 키에 넣는다. |
| 5. 같은 회원이 두 서버에 걸친 연결로 10개를 동시에 보내면 정확히 5개만 전달된다 | ✅ 충족 | `ChatWebSocketIntegrationTest.java:129`는 실제 Redis를 공유하는 두 번째 Spring 컨텍스트와 별도 핸들러를 준비한다. `ChatWebSocketIntegrationTest.java:654`는 양쪽 서비스에서 제한이 적용되는 것을 먼저 확인하고, 인스턴스마다 5개 연결을 사용해 함께 보낸다. 관찰자 `CHAT` 5개와 추가 프레임 부재를 확인하며 각 발신 연결에서 동일 `CHAT` 분량과 발신별 오류 유무를 대조한다. 연결 객체는 모의 WebSocket이며 Redis·서비스·핸들러는 실제 구현이다. `ChatService.java:27`~`:38`의 조회·기록·발행이 하나의 Redis 스크립트에서 이루어진다. |
| 6. 회원 A가 막혀도 회원 B의 메시지가 전달된다 | ✅ 충족 | `ChatWebSocketIntegrationTest.java:737`은 한 회원의 거절을 먼저 확인한 뒤 다른 회원의 `SENT`와 실제 관찰자 수신을 확인한다. `ChatService.java:92`에서 각각의 회원에 다른 제한 키를 사용한다. |
| 7. 채널 페이지에서 차단 안내가 발신자 채팅 목록에만 보인다 | ✅ 충족 | `ChatPanel.test.tsx:185`는 소켓 이벤트를 실제 `useChat.ts:27`로 통과시키고 `ChatPanel.tsx:64`의 안내 문구와 입력 활성 상태를 단언한다. `ChannelPage.tsx:90`에서 이 패널을 사용하고, 발신자 범위는 AC 1의 백엔드 통합 테스트가 확인한다. |

### 요약

AC 7개 중 ✅ 7개. 승인된 방어 후 범위를 확인했다. Redis 테스트의 10초 만료와 거절된 전송의 미기록도 `ChatWebSocketIntegrationTest.java:779`, `:818`에서 확인했다. `f9f2eba..9cde76b`에는 채팅 코드·테스트와 #66 시나리오 문서만 포함된다.

### 갭이 있는 AC에 대한 추가 시나리오

없음.

### 가짜 테스트 목록

없음. 핸들러 단위 테스트는 서비스 반환값을 모의하지만 실제 핸들러가 발신 WebSocket으로 보낸 프레임을 캡처한다. Redis 통합 테스트는 실제 제한 판정과 발행 범위를 별도로 확인한다.

### 실행한 명령 목록

1. `Get-Content -Raw C:/tdd-harness/agents/ac-verifier.md` → 검증·기록 절차 확인.
2. `gh issue view 66 --json body,url` → GitHub 인수 조건 7개 확인.
3. `Get-Content .claude/harness.json`, `Get-Content docs/result/scenarios/issue-66.md`, `rg -n '^##.*C3|chat:rate|도배' docs/result/prd/chat.md` → 시나리오 10개, 경계 결정, Green 기록과 PRD C3 확인.
4. `git status --short --branch`, `git diff --name-only f9f2eba..9cde76b`, `git diff --check f9f2eba..9cde76b`, `git rev-parse --short HEAD` → 검증한 커밋과 변경 범위 확인. 공백 검사 출력 없음.
5. `rg -n`과 `Get-Content`로 채팅 구현·테스트·채널 페이지의 번호를 확인하고 단언과 Redis 처리 순서를 읽음.
6. `Get-ChildItem backend/build/test-results/test -Name 'TEST-*Chat*.xml'`과 `rg -n` → 검토 시점의 최근 XML은 Nginx 단독 실행 결과만 남아 있었다. 채팅 실행 결과는 Green 기록을 참고했고, 이번 독립 검증에서는 테스트를 재실행하지 않았다.

## 리팩토링 검토

`ChatService`, `ChatSendResult`, `ChatWebSocketHandler`, `useChat`의 변경부를 검토했다. 회원별 집계는 PRD C3의 전송 스크립트 한 곳에 있고 오류 안내는 기존 발신 연결과 메시지 목록을 사용한다. 중복·책임·네이밍·복잡도·컨벤션 기준으로 제안할 변경이 없었다.

## 보안 점검

| 분류 | 결과와 근거 |
| --- | --- |
| 즉시 수정 필요 | 로컬 점검에서 발견된 항목 없음. Gradle의 기존 `compileJava`·`compileTestJava` 결과와 프런트의 `tsc -b`를 확인했다. 전송 처리에서 로그인·방송·입력 길이를 검사하고, 회원 ID는 인증된 WebSocket 연결에서 얻는다. Redis 스크립트는 키와 데이터를 인자로 받아 JSON을 인코딩하며 제한 오류는 발신 연결에만 전송한다. |
| 권장 수정 | #66 변경에서 발견된 항목 없음. 비밀값 패턴, `.env` 변경, 클라이언트 노출 환경변수 및 개인정보 로그 추가를 찾지 못했다. |
| 무시 가능 | 로컬 점검에서 따로 분류할 항목 없음. |

`backend/build.gradle.kts`, `frontend/package.json`, `frontend/package-lock.json`은 #66에서 변경되지 않았다. `npm audit` 실행은 의존성 메타데이터를 외부 npm 레지스트리로 전송하는 데 필요한 사용자 승인이 없어 자동 심사에서 거절됐다. 레지스트리 기반 취약점 확인은 미완료다.
