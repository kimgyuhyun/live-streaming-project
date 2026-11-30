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
