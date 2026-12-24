# 이슈 #176 — 사이트를 열어 두면 새 알림이 바로 뜬다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/176
> PRD: `docs/result/prd/viewer.md`
> 담당: 미지정
> 상태: 시나리오 승인
> 승인 범위: PR 생성까지

---

## 시그니처

### 관련 ADR

기술 결정 V8을 따르고, 안 읽은 수와 읽음 처리는 V7을 따른다. 확정 사양 7절 "실시간 표시"가 화면 동작의 기준이다. 새 라이브러리와 테이블은 없다.

### 타입

백엔드는 모두 `com.livestream.notification`에 둔다.

- `NewNotification(long broadcastId, long channelId, String channelName, String title, OffsetDateTime startedAt)`. Redis 채널 `notification:new`의 내용이자 SSE(서버가 HTTP 응답 하나를 열어 두고 계속 보내는 방식) 이벤트 `notification`의 내용이다. 필드 이름과 시각 형식은 알림함 목록과 같다.
- `NotificationMapper.findNew(long broadcastId): NewNotification`, `findRecipients(long broadcastId): List<Long>`. 받을 회원은 `(broadcast_id, member_id)` 색인으로 읽는다.
- `NotificationPublisher.publish(long broadcastId): void`. 커밋한 뒤 `NotificationScheduler.run()`이 부른다. 실패는 "발행 실패"로 따로 기록하고 던지지 않는다. 만든 알림이 0개면 부르지 않는다(이미 만들었거나, 10분이 지났거나, 받을 회원이 없다).
- `NotificationScheduler(NotificationMapper mapper, NotificationService service, NotificationPublisher publisher)`.
- `NotificationStreams`(열린 연결 목록)
  - `open(long memberId): SseEmitter`, `register(long memberId, SseEmitter emitter): void`(테스트가 막힌 연결을 넣을 수 있게 나눈다)
  - `onMessage(Message message, byte[] pattern): void`(Redis 수신), `heartbeat(): void`(25초마다), `stop(): void`(서버를 내릴 때)
  - 연결마다 가상 스레드로 보낸다. 시간이 다 된 연결은 스스로 끝맺는다.
- `NotificationRedisConfig.notificationRedisMessageListenerContainer(RedisConnectionFactory, NotificationStreams): RedisMessageListenerContainer`. 서버가 뜰 때 `notification:new`를 한 번 구독하고 연결이 드나들어도 바꾸지 않는다.
- `NotificationStreamController.stream(LoginMember member): SseEmitter` — `GET /api/me/notifications/stream`. 알림함과 컨트롤러를 나눈 이유는 「Green 기록」에 있다.
- 연결 시간은 `app.notification.stream-timeout`, 기본 `30m`. `application.yml`에는 적지 않고 테스트만 짧게 준다.

화면

- `NewNotification = Omit<NotificationItem, 'readAt'>`(`api/notifications.ts`)
- `useNotificationStream(handlers: { onNotification(item: NewNotification): void; readUnread(): Promise<void> }): void`(`components/useNotificationStream.ts`). 열기·닫기·다시 열기만 맡는다. `readUnread`가 `ApiError` 401로 실패하면 더 열지 않는다.
- 숫자는 방송 ID 집합으로 센다. 안 읽은 것을 읽은 결과에 읽는 동안 연결로 받은 ID를 합친다. 목록에서 받았거나 읽음 처리한 ID가 연결로 오면 버린다.

### 설정

- `SecurityConfig`(재현되지 않아 고치지 않았다): 닫히는 연결의 뒷처리(ASYNC 디스패치)만 통과시킨다. 처음 들어온 요청은 이미 권한 검사를 지났다. 경로 규칙은 그대로다. 재현되지 않으면 고치지 않는다.
- `infra/nginx/nginx.conf`: `location = /api/me/notifications/stream`에 `proxy_buffering off`, 새 영역 `notification_per_ip`로 `limit_conn 10`, 429. 요청 수 제한은 `/api/`와 같다.
- `application.yml`: `server.tomcat.connection-timeout: 5s`, `server.tomcat.keep-alive-timeout: 60s` (아래 "실측" 참고. 이슈의 "건드리는 것" 밖이라 2026-12-25 따로 승인받았다)
- `CLAUDE.md`: "가상 스레드" 값을 "사용 안 함(채팅·알림 전송 일부에서만 직접 띄운다)"로 바꾼다.

### 실측 (2026-12-25, 이 저장소의 의존성으로 만든 작은 앱)

| 무엇 | 결과 |
| --- | --- |
| Tomcat의 쓰기 제한 시간 | 기본 60초. 읽지 않는 상대에게 20MB를 보내자 60초 뒤 실패했다 |
| 정상 연결을 닫고 서버를 내림 | 0.1초 |
| 막힌 연결이 있을 때 서버를 내림 | 우리 5초 뒤에 Spring의 종료 대기 10초와 Tomcat의 5초가 더해져 17초를 더 기다렸다. `AsyncContext.complete()`, Tomcat `CLOSE_NOW`, 보내는 스레드 중단 모두 막힌 쓰기를 풀지 못했다 |
| `server.tomcat.connection-timeout: 5s`를 준 뒤 | 막힌 쓰기가 5초에 끝나고, 닫기를 마친 뒤 종료는 0.2초였다 |
| Redis가 꺼진 채 서버가 뜸 | 알림 구독은 시작할 때 예외를 던진다. 지금도 세션 저장소가 같은 때 실패해 앱이 뜨지 않으므로 달라지는 것이 없다 |

`connection-timeout`은 요청을 읽을 때와 응답을 쓸 때 한 번 멈출 수 있는 시간이다. nginx가 요청과 응답을 모아서 주고받는 경로에서는 5초를 멈출 일이 거의 없다. 채팅은 전송 제한 5초를 따로 갖고 있다. 쉬는 연결을 5초에 끊으면 재사용하던 쪽(MediaMTX의 키 확인)이 실패할 수 있어 `keep-alive-timeout`은 지금 값 60초로 고정한다.

### 에러 케이스

| 상황 | 에러 코드 | HTTP |
| --- | --- | --- |
| 비로그인으로 스트림을 부름 | UNAUTHENTICATED | 401 |
| 한 IP의 알림 연결 11번째 | RATE_LIMITED(nginx) | 429 |

### 컴포넌트 Props (화면이 있는 경우)

`NotificationBell({memberId: number})` 그대로다. 짧은 안내는 이 부품 안에 있고 두 헤더가 함께 쓴다.

### 이 이슈에서 만들지 않는 것

놓친 안내 다시 띄우기, 발행 재시도, 푸시, 채팅 연결과 합치기, nginx 메모리 한도(#100), 연결 수·1만 명 전달 측정(배포 후).

## 범위 확인

- 저장 구조: 테이블 없음, Redis Pub/Sub `notification:new`. 목록과 같다.
- API: `GET /api/me/notifications/stream`. 목록과 같다.
- 기존 파일: `NotificationScheduler`·`NotificationController`·`NotificationMapper`와 XML, `NotificationBell`과 CSS, `api/notifications.ts`, `nginx.conf`, `CLAUDE.md`, `SecurityConfig`(재현되면), 관련 테스트.
- **목록 밖:** `application.yml`의 Tomcat 시간 두 줄. 2026-12-25 승인받았다.

---

## 테스트 시나리오

### 정상

- [x] [정상] `NotificationStreams` — should deliver the channel name and title to two followers on different servers but not to a member who does not follow when one server creates the notification
- [x] [정상] `NotificationStreams` — should deliver to every open connection of the same member when a notification arrives
- [x] [정상] `NotificationStreams` — should keep receiving on the open connection and on a new one when Redis stops and starts again
- [x] [정상] `NotificationStreams` — should close open connections and finish shutting down within five seconds when the server stops
- [x] [정상] `NotificationStreams` — should close the connection without warning or error logs when the time limit passes for a member who is still signed in
- [x] [정상] `nginx.conf` — should keep the stream open for 70 quiet seconds and pass the next notification at once when the connection goes through nginx
- [x] [정상] `NotificationBell` — should raise the count by one and show the channel name and title linking to the channel when a notification arrives
- [x] [정상] `NotificationBell` — should replace the notice and count both when another notification arrives while one is shown
- [x] [정상] `NotificationBell` — should put the item on top and mark it read without a notice when a notification arrives while the inbox is open
- [x] [정상] `useNotificationStream` — should read unread notifications once each time the stream opens when the browser reconnects by itself
- [x] [정상] `useNotificationStream` — should close the stream while the tab is hidden and open a new one when the tab is visible again

### 경계

- [x] [경계] `NotificationStreams` — should not read recipients from the database when no member is connected
- [x] [경계] `NotificationStreams` — should close the connection without warning or error logs when the time limit passes after the member signed out
- [x] [경계] `NotificationStreams` — should limit a connection to 30 minutes when no other limit is configured
- [x] [경계] `NotificationStreams` — should send the first empty signal by itself within 25 seconds when the connection is quiet
- [x] [경계] `NotificationStreams` — should close a connection immediately when it opens while the server is stopping
- [x] [경계] `NotificationScheduler` — should not publish when no notification was created
- [x] [경계] `nginx.conf` — should accept ten streams and reject the eleventh with a 429 JSON body while the same address still opens ten chat connections
- [x] [경계] `NotificationBell` — should keep the notice at 4999 milliseconds and remove it at 5000 milliseconds when nothing else arrives
- [x] [경계] `NotificationBell` — should raise only the count when the member is viewing that channel page
- [x] [경계] `NotificationBell` — should count once when the same notification was already in the unread lookup before it arrived on the stream
- [x] [경계] `NotificationBell` — should count a notification that arrives during an unread lookup whose response does not contain it
- [x] [경계] `NotificationBell` — should ignore a late notification when the inbox already listed it as read
- [x] [경계] `NotificationBell` — should correct the count without showing a past notice when the tab becomes visible again
- [x] [경계] `NotificationBell` — should load and mark the whole first page when a notification arrives after the first page failed
- [x] [경계] `useNotificationStream` — should wait one second first and never more than 30 seconds when reopening keeps failing

### 예외

- [x] [예외] `NotificationStreams` — should deliver at once to a healthy connection when another connection is blocked
- [x] [예외] `NotificationStreams` — should drop a blocked connection by the second signal and send nothing more to it when it never finishes sending
- [x] [예외] `NotificationStreams` — should drop a connection when sending to it fails
- [x] [예외] `NotificationStreams` — should leave no warning or error logs when the next signal finds that the browser has already left
- [x] [예외] `NotificationStreams` — should finish shutting down within the five second budget when a real client stopped reading
- [x] [예외] `NotificationStreams` — should reject the stream with 401 when unauthenticated
- [x] [예외] `NotificationScheduler` — should keep every created notification and process the next broadcast when publishing fails
- [x] [예외] `NotificationScheduler` — should keep broadcast viewing and chat functional when publishing fails
- [x] [예외] `NotificationBell` — should keep the item and restore only the count when marking an arrived notification fails
- [x] [예외] `NotificationBell` — should show the signed out screen and stop reconnecting when the unread lookup returns 401
- [x] [예외] `useNotificationStream` — should reopen after a rejected response only when the unread lookup succeeds
- [x] [예외] `overlay` — should open no stream and show no notice when an OBS overlay page is shown

---

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈 |
| --- | --- | --- |
| [예외] `NotificationStreams` — should reject the stream with 401 when unauthenticated | `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:70` | 커밋 89e45da |
| [예외] `overlay` — should open no stream and show no notice when an OBS overlay page is shown | `frontend/src/router.tsx:83`부터 세 경로. 헤더가 있는 틀 밖에 있다 | 커밋 36ed216 |

---

## 기대값이 바뀌는 기존 테스트

없음

---

## 준비 코드만 바뀌는 기존 테스트

| 테스트 | 바꿀 것 |
| --- | --- |
| `backend/src/test/java/com/livestream/notification/NotificationIntegrationTest.java:120`, `:210` | `NotificationScheduler` 생성자에 발행기 인자를 넣는다 |
| `frontend/src/components/NotificationBell.test.tsx` | jsdom에 없는 `EventSource`를 바로 열리는 가짜로 둔다. 회원 변경 테스트의 `render`를 `QueryClientProvider`로 감싼다 |
| `frontend/src/components/Header.test.tsx`, `frontend/src/layouts/StudioLayout.test.tsx` | `EventSource` 가짜를 둔다 |

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 다른 서버의 팔로워 2명에게만 뜬다. 5초 뒤 사라지고 누르면 채널로 간다 | 테스트 + 수동 확인 | 두 서버 전달과 팔로우하지 않은 회원: `NotificationStreams` two followers on different servers. 숫자·이름·제목·링크: `NotificationBell` raise the count by one. 5초: 4999/5000. 안내의 자리와 좁은 폭의 잘림은 창 없는 브라우저로 보고 「안내 화면 확인」 절에 적는다 |
| 2. 새것으로 바뀌고 모두 센다. 그 채널이면 숫자만. 알림함이 열려 있으면 맨 위 + 읽음 | 테스트 | replace the notice and count both, raise only the count, put the item on top and mark it read |
| 3. 읽은 뒤 같은 알림이 연결로 와도 한 번. 읽은 알림이 늦게 와도 되살아나지 않는다 | 테스트 | count once when the same notification was already, ignore a late notification |
| 4. 가린 동안 연결이 없고 돌아오면 숫자가 맞고 지난 안내가 없다 | 테스트 | close the stream while the tab is hidden, correct the count without showing a past notice |
| 5. 끊김·502 뒤 다시 붙고 숫자가 맞는다. 1초~30초. 못 읽으면 열지 않는다 | 테스트 | read unread notifications once each time the stream opens, wait one second first and never more than 30 seconds(999/1000ms, 30초 상한), reopen after a rejected response only when |
| 6. 로그인이 풀리면 그만두고 로그아웃 화면. 비로그인 401. 30분마다 닫힘. 로그가 남지 않는다 | 테스트 | show the signed out screen, reject the stream with 401, limit a connection to 30 minutes, close the connection without warning(로그인 유지·로그아웃 둘 다). 뺀 경계: 29분 59초 — 시간은 컨테이너가 재고 우리는 값만 준다 |
| 7. 정상 연결은 바로. 막힌 연결은 25초 신호 두 번 전에 빠진다 | 테스트 | deliver at once to a healthy connection, drop a blocked connection by the second signal, first empty signal by itself within 25 seconds |
| 8. 발행이 실패해도 알림은 남고 방송·채팅은 그대로. 다시 보면 숫자에 있다 | 테스트 | keep every created notification, keep broadcast viewing and chat, correct the count without showing a past notice |
| 9. nginx로 70초 뒤에도 온다. 11번째 429, 채팅은 10개 | 테스트 | nginx.conf 두 시나리오 |
| 10. 서버를 내리면 먼저 닫힌다. 막혀도 5초를 넘기지 않는다 | 테스트 | close open connections and finish shutting down, finish shutting down within the five second budget(읽지 않는 실제 접속) |
| 11. OBS 화면에는 연결도 안내도 없다 | 테스트 | `overlay` |

**커버리지:** AC 11개 / 시나리오 38개 / 미커버 0개 / 테스트 아닌 확인 1개(AC 1의 자리·폭)

---

## 놓치기 쉬운 위험

| 위험 (위험한 것부터) | 처리 | 근거 |
| --- | --- | --- |
| 알림이 다른 회원에게 간다 | 시나리오 | [정상] `NotificationStreams` — should deliver the channel name and title to two followers on different servers but not to a member who does not follow when one server creates the notification |
| Redis가 껐다 켜진 뒤 구독이 돌아오지 않아 조용히 알림이 끊긴다 | 시나리오 | [정상] `NotificationStreams` — should keep receiving on the open connection and on a new one when Redis stops and starts again |
| 안 읽은 것을 읽는 사이에 온 알림을 늦은 응답이 지운다 | 시나리오 | [경계] `NotificationBell` — should count a notification that arrives during an unread lookup whose response does not contain it |
| 첫 조회가 실패한 알림함에 알림이 끼어들면 "다시 시도"가 그 뒤 묶음만 불러 나머지가 빠진다 | 시나리오 | [경계] `NotificationBell` — should load and mark the whole first page when a notification arrives after the first page failed |
| 서버를 내리는 5초 사이에 화면이 다시 붙어 종료를 붙잡는다 | 시나리오 | [경계] `NotificationStreams` — should close a connection immediately when it opens while the server is stopping |

## Red 기록

### 기존 구현으로 통과
- `should reject the stream with 401 when unauthenticated` — `backend/src/main/java/com/livestream/common/security/SecurityConfig.java:70`
- `should open no stream and show no notice when an OBS overlay page is shown` — `frontend/src/router.tsx:83`

### 선언했지만 실패 (일반 Red로 처리)
없음

### Red에서 고친 테스트
없음

### 실행 결과

- 백엔드(Gradle, 종료 코드 1): 새 테스트 20개 중 19개 실패, 1개 통과(위 선언). `NotificationIntegrationTest`의 기존 테스트는 모두 통과. 실패 이유는 `not implemented`, 스트림이 200 대신 500(stub이 던진 예외), 발행이 불리지 않음이다.
- 프론트(Vitest, 종료 코드 1): 새 테스트 17개 중 16개 실패, 1개 통과(위 선언). `Header`·`StudioLayout`·`NotificationBell`의 기존 테스트는 모두 통과. 실패 이유는 훅의 `not implemented`와 연결이 열리지 않음이다.

## 안내 화면 확인

Chrome을 창 없이 띄워 실제 두 헤더와 스타일을 모의 응답으로 그리고 알림 하나를 연결로 보냈다. 안내의 좌표는 getBoundingClientRect로 읽었다. 화면 높이는 300px이다.

| 화면 | 안내 좌우 | 안내 위아래 | 링크의 표시 폭 / 내용 폭 |
| --- | --- | --- | --- |
| 360px 일반 헤더, 짧은 제목 | 16~329px(스크롤 막대를 뺀 폭 345px) | 208~284px | 311 / 311px |
| 360px 일반·스튜디오 헤더, 띄어쓰기 없는 긴 이름과 제목 | 16~329px | 124~284px | 311 / 311px |
| 1024px 일반 헤더 | 673~993px(폭 1009px) | 208~284px | 318 / 318px |

캡처에서 안내는 아래 오른쪽에 있고, 긴 글은 줄이 바뀌어 잘리지 않았다. 가로 스크롤은 생기지 않았다. 5초 동안 방송 화면의 오른쪽 아래(채팅 입력 자리)를 덮을 수 있다. 자리는 V8이 정했다.

## Green 기록

### 구현하면서 정한 것

- **로그아웃한 회원의 연결이 닫힐 때의 오류는 재현되지 않았다.** 연결 시간을 2초로 준 실제 앱에서 세션을 지운 뒤 닫히게 했고 경고·오류·접근 거부 기록이 없었다. 그래서 SecurityConfig를 고치지 않았다.
- **대신 탭을 닫은 상대에게 보낼 때마다 톰캣이 오류 로그 두 건을 남기는 것을 찾았다.** 시나리오 한 줄(`should leave no warning or error logs when the next signal finds that the browser has already left`)을 더하고 실패를 본 뒤 고쳤다. 승인받은 37개에 없던 것이다.
- 그 처리(IOException)를 알림함과 같은 컨트롤러에 두면 요청 본문을 읽다 난 오류까지 받아 400이 200으로 바뀐다(기존 테스트가 잡았다). 그래서 스트림만 `NotificationStreamController`로 나눴다. 주소와 응답은 승인받은 그대로다.
- 연결을 열면 `retry:3000`을 먼저 보낸다. Spring은 첫 이벤트를 보낼 때 응답 헤더를 보내므로, 없으면 화면이 연결된 것을 다음 신호까지(최대 25초) 모른다. 3초는 크롬의 기본값과 같다.

### 준비 코드 수정

없음(Red에서 미리 찾은 것만 고쳤다)

### 장치에 기대는 테스트

- `should finish shutting down within the five second budget when a real client stopped reading` — backend/src/main/resources/application.yml:41
- `should accept ten streams and reject the eleventh with a 429 JSON body while the same address still opens ten chat connections` — infra/nginx/nginx.conf:110
- `should drop a blocked connection by the second signal and send nothing more to it when it never finishes sending` — backend/src/main/java/com/livestream/notification/NotificationStreams.java:103
- `should close a connection immediately when it opens while the server is stopping` — backend/src/main/java/com/livestream/notification/NotificationStreams.java:74
- `should close the connection without warning or error logs when the time limit passes for a member who is still signed in` — backend/src/main/java/com/livestream/notification/NotificationStreams.java:53
- `should leave no warning or error logs when the next signal finds that the browser has already left` — backend/src/main/java/com/livestream/notification/NotificationStreamController.java:32

### 실행 결과

- 백엔드: 알림 패키지와 `SecurityConfigTest`·`NginxChatConnectionLimitTest`·`NginxRateLimitTest` 86개 통과, 건너뜀 0. 3분 12초(그중 70초는 조용한 연결 시나리오가 실제로 기다린다)
- 프론트: `src/components`·`src/layouts`·`router.test.tsx` 191개 통과, 린트 새 경고 없음
