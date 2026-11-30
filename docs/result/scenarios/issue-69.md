# 이슈 #69 — 데모 방송에 채팅 봇이 말한다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/69
> PRD: `docs/result/prd/chat.md`
> 담당: chat
> 상태: 시나리오 승인

## 시그니처

PRD의 Redis Pub/Sub 전달 경로와 방송 상태 키를 사용한다. 봇은 Spring이 5초마다 호출하는 `DemoChatBot.run()`에서 한 회차를 처리한다. Redis 잠금은 `ViewerCounter`와 같은 `SET NX`와 4초 만료를 사용한다. 방송 종료와 발행 순서는 Redis에서 방송 상태 키 확인과 발행을 한 번에 처리해 정한다.

```java
class DemoChatBot {
    DemoChatBot(ChannelMapper channelMapper, StringRedisTemplate redis, ObjectMapper objectMapper);
    void run();
}

interface ChannelMapper {
    List<Long> findDemoChannelIds();
}
```

데모 여부는 채널 테이블에서, 방송 중 여부는 `chat:live:{채널ID}`에서 읽는다. 전송용 `ChatMessage` 형식에 `CHAT`, `채팅봇`, 문장, `BOT`, 서버 시각을 담는다. 공개 API나 오류 코드는 추가하지 않는다.

문장 목록은 `방송에 오신 것을 환영합니다!`, `오늘도 즐겁게 시청해 주세요.`, `채팅으로 인사를 나눠 보세요!`다.

화면은 `useChat`에서 `BOT`을 채팅 메시지의 표시 값으로 보존한다. `ChatAuthor`는 기존 `nickname: string`, `badge: ChatMessage['badge']` 속성으로 닉네임 옆에 `봇`을 그린다. 방송 채팅과 스튜디오 채팅이 이 컴포넌트를 공유한다. 표시에는 기존 채팅 칸의 간격과 색상 토큰을 쓴다.

## 테스트 시나리오

### 정상

- [x] [정상] `DemoChatBot.run` — should deliver a listed bot message with the bot nickname and badge to the live demo chat connection
- [x] [정상] `ChatPanel` — should show the bot badge beside only the bot nickname in a mixed chat list

### 경계

- [x] [경계] `DemoChatBot.run` — should deliver exactly one bot message to each live demo room when two servers run concurrently
- [x] [경계] `DemoChatBot.run` — should deliver a bot message again when the next round starts after the lock expires

### 예외

- [x] [예외] `DemoChatBot.run` — should skip a non-demo channel that is live
- [x] [예외] `DemoChatBot.run` — should skip a demo channel that is offline

## 기존 구현으로 이미 동작하는 시나리오

없음

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오와 근거 |
| --- | --- | --- |
| 1. 방송 중인 데모 채팅 연결이 `BOT`, `채팅봇`, 문장 목록의 메시지를 받는다 | 테스트 | 실제 Redis 구독과 채팅 핸들러를 통해 전달된 JSON의 타입, 닉네임, 표시, 문장을 확인한다 |
| 2. 두 서버가 동시에 실행해도 채팅방마다 한 번만 내보낸다 | 테스트 | 하나의 Redis를 사용하는 서버 컨텍스트 2개와 데모 채팅방 2개에서 방마다 메시지 1개를 확인한다. 뺀 경계 0건은 수신 대기 단언에서, 2건은 추가 수신 단언에서 실패한다. 만료 직전과 정확한 만료 순간은 클라이언트 시계로 안정적으로 맞출 수 없어 같은 회차의 즉시 재진입과 Redis가 만료를 확인한 뒤의 재진입을 검증한다 |
| 3. 방송 중인 일반 채널에는 메시지가 없다 | 테스트 | 방송 상태 키와 채팅 연결을 만든 일반 채널에서 발행이 없음을 확인한다 |
| 4. 오프라인 데모 채널에는 메시지가 없다 | 테스트 | 방송 상태 키를 지운 뒤 유지된 채팅 연결에서 발행이 없음을 확인한다 |
| 5. `BOT` 메시지의 닉네임 옆에 봇 표시가 보인다 | 테스트 | 소켓으로 일반 메시지와 봇 메시지를 넣고 닉네임과 표시의 인접 관계 및 일반 메시지에 봇 표시가 없음을 확인한다 |

**커버리지:** AC 5개 / 시나리오 6개 / 미커버 0개 / 테스트 아닌 확인 0개

## Red 기록

- Oracle과 Redis를 띄우는 통합 테스트는 전체 스위트에서 한 번에 실행했다. 새 백엔드 테스트 5개는 `DemoChatBot.run()`의 `UnsupportedOperationException("not implemented")`으로 실패했고 기존 619개는 통과했다.
- 프런트 테스트 1개는 메시지에 `봇` 요소가 없어 실패했다. 기존 테스트 191개는 통과했다.
- 시나리오 대조에서 테스트 이름 6개가 일치했다.

### 기존 구현으로 통과

없음

### 선언했지만 실패 (일반 Red로 처리)

없음

### Red에서 고친 테스트

없음

## 중복 발행 재현

`gradlew test --tests '*ChatWebSocketIntegrationTest*BotRound.sendsOncePerRoom'`에서 실제 Redis를 공유하는 서버 두 대가 동시에 한 회차를 실행했다. 잠금 추가 전 두 데모 채팅방은 각각 2건을 받았다. 테스트는 기대 `[1, 1]`, 실제 `[2, 2]`로 실패했다.

같은 테스트는 `SET NX`와 4초 만료를 적용한 뒤 두 방의 건수 `[1, 1]`로 통과했다. Redis 잠금이 만료된 뒤 다음 회차에서도 다시 발행했다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-01)

### AC 1 — 방송 중인 데모 채팅방 연결에 봇 메시지가 전달된다

✅ 충족

- 테스트 — `should deliver a listed bot message with the bot nickname and badge to the live demo chat connection` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:619`)
- 구현 — `DemoChatBot.run()` (`backend/src/main/java/com/livestream/chat/DemoChatBot.java:39`), 채팅방 구독과 전달 (`backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:52`, `backend/src/main/java/com/livestream/chat/ChatWebSocketHandler.java:112`)
- 근거 — 첫 서버에서 봇을 실행해 두 번째 서버의 익명 연결에 도착한 프레임을 파싱한다. `CHAT`, `채팅봇`, `BOT`, 문장 목록 포함 여부를 각각 단언한다. 봇 발행은 사람 메시지와 동일한 `chat:{채널ID}` 구독 및 전달 경로를 타며 회원 전송 처리를 호출하지 않는다.

### AC 2 — 같은 Redis를 쓰는 두 서버가 동시에 실행해도 데모 채팅방마다 한 건만 발행한다

✅ 충족

- 테스트 — `should deliver exactly one bot message to each live demo room when two servers run concurrently` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:635`), `should deliver a bot message again when the next round starts after the lock expires` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:678`)
- 구현 — 4초 만료와 `setIfAbsent` (`backend/src/main/java/com/livestream/chat/DemoChatBot.java:17`, `backend/src/main/java/com/livestream/chat/DemoChatBot.java:41`), `ViewerSnapshot.tryLock()` (`backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java:27`, `backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java:39`), Spring 스케줄 등록 (`backend/src/main/java/com/livestream/chat/DemoChatBotScheduler.java:9`, `backend/src/main/java/com/livestream/chat/DemoChatBotScheduler.java:20`)
- 근거 — 서로 다른 Spring 컨텍스트의 봇 두 개가 같은 Redis를 사용한다. 래치로 두 작업의 시작을 맞추고 두 완료를 기다린 뒤 각 방 첫 메시지 수신과 추가 메시지 개수를 검사해 정확히 `[1, 1]`을 단언한다. 만료 테스트는 Redis에서 양수이며 4초 이하인 TTL을 읽고 키가 사라진 뒤 다음 회차의 봇 메시지를 확인한다. 정확한 TTL 설정 4초와 고정 실행 주기 5초는 구현에서 확인했다. 두 테스트가 동시 경쟁과 만료 이후의 경계를 다룬다.

### AC 3 — 방송 중인 일반 채널에는 봇 메시지가 없다

✅ 충족

- 테스트 — `should skip a non-demo channel that is live` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:698`)
- 구현 — `findDemoChannelIds` (`backend/src/main/resources/mapper/channel/ChannelMapper.xml:61`), `DemoChatBot.run()` (`backend/src/main/java/com/livestream/chat/DemoChatBot.java:44`)
- 근거 — 일반 채널을 만들고 방송 중 키를 넣은 뒤 실제 Redis 구독을 확인한다. 봇 실행 뒤 연결의 수신 큐가 비어 있다. 조회의 `demo = 1` 조건으로 일반 채널은 발행 대상에서 제외된다.

### AC 4 — 오프라인 데모 채널에는 봇 메시지가 없다

✅ 충족

- 테스트 — `should skip a demo channel that is offline` (`backend/src/test/java/com/livestream/chat/ChatWebSocketIntegrationTest.java:710`)
- 구현 — Redis 상태 키 검사 및 발행 (`backend/src/main/java/com/livestream/chat/DemoChatBot.java:22`, `backend/src/main/java/com/livestream/chat/DemoChatBot.java:48`)
- 근거 — 데모 채널 연결과 구독을 유지한 상태에서 `chat:live:{채널ID}`를 삭제한다. 봇 실행을 마친 뒤 수신 큐가 비어 있다. Redis 스크립트는 그 키가 존재할 때만 발행한다.

### AC 5 — 채팅 목록에 봇 닉네임 옆으로 봇 표시가 보인다

✅ 충족

- 테스트 — `should show the bot badge beside only the bot nickname in a mixed chat list` (`frontend/src/components/ChatPanel.test.tsx:143`)
- 구현 — 수신 값 보존 (`frontend/src/components/useChat.ts:40`), 닉네임과 봇 표시 렌더링 (`frontend/src/components/ChatAuthor.tsx:7`), 목록에서 공통 작성자 렌더링 호출 (`frontend/src/components/ChatPanel.tsx:58`, `frontend/src/pages/StudioBroadcastPage.tsx:364`)
- 근거 — 봇과 시청자의 소켓 메시지를 함께 넣고 봇 표시의 직전 형제가 `채팅봇` 닉네임인지 확인한다. 시청자 행에는 표시가 없다.

### 요약

AC 5개 중 ✅ 5 / ⚠️ 0 / ❌ 0

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음

### 가짜 테스트 목록

없음

### 실행한 명령 목록

1. `Get-Content -Raw C:/tdd-harness/agents/ac-verifier.md` 및 `Get-Content .claude/harness.json -TotalCount 6`으로 판정 절차와 시나리오 경로를 확인했다.
2. `gh issue view 69 --json number,title,body`로 AC 5개와 5초 주기 및 4초 잠금 조건을 확인했다.
3. `git log -1 --oneline`, `git status --short --branch`, `Get-Content docs/result/scenarios/issue-69.md`로 Green 커밋 `f49325d`, 작업 브랜치, 시나리오와 측정 기록을 확인했다.
4. `rg -n`, `rg -n -C`, `Get-Content`로 봇 스케줄러, Redis 잠금 및 발행 경로, 데모 조회, 연결 수신 단언, 프런트 표시와 테스트의 관련 줄을 확인했다.
5. `node C:/tdd-harness/scripts/check-scenarios.mjs 69 main...feat/chat/issue-69`에서 시나리오와 테스트 각 6개가 일치했다.
6. `Get-ChildItem backend/build/test-results/test -Filter '*ChatWebSocketIntegrationTest*BotRound*.xml'`과 XML 파싱으로 Green에서 신규 백엔드 테스트 5개 실행, 실패 0을 확인했다. `git diff --name-only main...feat/chat/issue-69`로 구현과 테스트 파일 범위를 확인했다.
7. 프런트 디렉터리에서 `npm test -- --run src/components/ChatPanel.test.tsx`를 실행해 테스트 6개가 통과했다.

## 리팩토링 점검

이번 변경 파일을 중복, 책임, 이름, 복잡도, 프로젝트 컨벤션 기준으로 검토했다. 회차 실행과 Spring 스케줄 등록은 기존 `ViewerCounter`와 `ViewerCountScheduler`처럼 분리했다. 두 채팅 화면은 `useChat`과 `ChatAuthor`를 공유한다. 추가 리팩토링 대상은 없었다.

## 전체 검증

- JDK 21과 Docker에서 실행한 백엔드 테스트 624개와 프런트 Vitest 192개가 통과했다. 첫 Green 전체 실행에서는 기존 Nginx 테스트가 Docker 서브넷 중복으로 초기화에 실패했다. 서브넷이 비어 있을 때 코드 수정 없이 실행한 전체 테스트가 통과했다.
- 채널 매퍼에 데모 ID 조회가 추가되어 기존 승인 롤백 테스트 대역에도 해당 메서드의 위임을 추가했다. 기존 테스트의 검증 조건은 그대로다.
- 프런트 린트와 빌드가 통과했다. Vite는 500kB를 넘는 번들 경고를 출력했다. 하네스 커버리지 명령과 Playwright 설정은 비어 있다.

## 보안 점검

- JDK 21에서 `compileJava`, `compileTestJava`와 프런트 `tsc -b`가 통과했다. `npm audit --json`의 취약점은 0건이다.
- 봇 닉네임과 표시는 서버에 상수로 지정된다. 데모 채널 ID는 Oracle에서 읽고, Redis가 방송 상태 키를 확인한 채팅방에만 발행한다. 수신 메시지의 닉네임과 본문은 React 텍스트로 렌더링한다.
- 변경분에서 비밀값이나 개인정보 로깅을 찾지 못했다. `.env`와 의존성 파일의 변경도 없었다. 즉시 수정 또는 권장 수정 항목은 없다.
