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

### 리뷰 후 추가

- [x] [예외] `NotificationStreams` — should keep the connection and deliver both notifications when one signal fires while the first is still being sent and the second is waiting, and the first then finishes
- [x] [예외] `useNotificationStream` — should read unread notifications again after the retry delay when the lookup right after the stream opens fails without a 401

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

- `frontend/src/pages/StudioDonationsPage.test.tsx:55` — 가짜 `EventSource`를 둔다. 스튜디오 화면 전체를 그려 종이 연결을 여는데 jsdom에 `EventSource`가 없다. PR 전 전체 검증에서 테스트 3개가 실패해 찾았다. 단언은 그대로다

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

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-25). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

아래 테스트 경로에서 `stream`은 `backend/src/test/java/com/livestream/notification/`, `bell`은 `frontend/src/components/NotificationBell.test.tsx`, `hook`은 `frontend/src/components/useNotificationStream.test.ts`다. 구현의 `main`은 `backend/src/main/java/com/livestream/notification/`이다.

### AC 1 — Given 다른 서버에 붙은 팔로워 2명과 팔로우하지 않은 회원, When 한 서버가 알림을 만들면, Then 팔로워에게만 뜨고 5초 뒤 사라지며 누르면 채널로 간다

✅ 충족
- 테스트: `should deliver the channel name and title to two followers on different servers ...` (stream NotificationStreamIntegrationTest.java:103), `should raise the count by one ...` (bell:264), `should keep the notice at 4999 milliseconds and remove it at 5000 ...` (bell:313)
- 구현: `NotificationStreams.onMessage()` (main NotificationStreams.java:81), `receive()`와 안내 타이머 (frontend/src/components/NotificationBell.tsx:71, :108, :199)
- 근거: 실제 포트의 앱 2대에 HTTP로 붙어 두 팔로워가 이름과 제목을 받고 비팔로워는 받지 않는 것을 단언한다. 숫자 1→2, 링크 `/channels/77`, 4999ms와 5000ms 양쪽을 본다
- 수동 확인(자리·폭): `## 안내 화면 확인`에 절차와 360px·1024px의 좌표, 표시 폭/내용 폭이 있다. CSS의 fixed·right·bottom과 맞는다. 화면을 다시 열어 보지는 않았다

### AC 2 — Given 안내가 보이는 중, When 다른 알림이 오면, Then 새것으로 바뀌고 모두 센다. 그 채널이면 숫자만, 알림함이 열려 있으면 맨 위 + 읽음

✅ 충족
- 테스트: `should replace the notice and count both ...` (bell:280), `should raise only the count ...` (bell:327), `should put the item on top and mark it read ...` (bell:296)
- 구현: `receive()`, `isViewing()` (NotificationBell.tsx:67-88)
- 근거: 교체 뒤 4초에도 새 안내가 남아 5초를 새로 세는 것까지 본다. 알림함이 열렸을 때 순서, 읽음 요청 `[4]`, 안내 없음, 빈 숫자를 단언한다

### AC 3 — Given 안 읽은 것을 읽은 뒤 같은 알림이 연결로 옴, Then 한 번만 센다. 읽은 알림이 늦게 와도 되살아나지 않는다

✅ 충족
- 테스트: `should count once ...` (bell:337), `should ignore a late notification ...` (bell:362), `should count a notification that arrives during an unread lookup ...` (bell:349)
- 구현: 방송 ID 집합 `unread`, `listed`, `arrived` (NotificationBell.tsx:27-33, :44-49, :73, :148)
- 근거: 늦은 8은 버리고 다음 9는 세는 것을 함께 단언해 연결이 죽어서 통과하는 경우를 걸러 낸다

### AC 4 — Given 탭을 가림, When 알림이 오고 돌아오면, Then 가린 동안 연결이 없고 숫자가 맞으며 지난 안내가 없다

✅ 충족
- 테스트: `should close the stream while the tab is hidden ...` (hook:52), `should correct the count without showing a past notice ...` (bell:380)
- 구현: `followVisibility()` (frontend/src/components/useNotificationStream.ts:67), `clearNotice()` (NotificationBell.tsx:96)
- 근거: 가린 60초 동안 CLOSED이고 새 연결이 없다. 돌아오면 숫자가 3이고 안내가 없다

### AC 5 — Given 끊기거나 502, When 서버가 돌아오면, Then 다시 붙고 숫자가 맞는다. 1초~30초. 못 읽으면 열지 않는다

✅ 충족
- 테스트: `should read unread notifications once each time the stream opens ...` (hook:34), `should wait one second first and never more than 30 seconds ...` (hook:69), `should reopen after a rejected response only when the unread lookup succeeds` (hook:90)
- 구현: `connect()`, `scheduleRetry()` (useNotificationStream.ts:32-65)
- 근거: 999/1000ms와 29,999/30,000ms, 무작위 시간을 더한 뒤의 30초 상한을 본다. 읽기가 실패하면 연결 수가 1에 머문다. 숫자를 맞추는 `readUnread`는 AC 4의 bell:380과 같은 경로다. `EventSource`는 가짜이고, 실제 브라우저로는 확인하지 않았다
- 참고: 끊기기만 했을 때 브라우저가 스스로 붙는 간격은 서버가 보낸 `retry:3000`(3초)이다. 1초~30초는 화면이 직접 다시 여는 간격이며, V8의 구분과 같다

### AC 6 — Given 로그인이 풀린 회원, Then 그만두고 로그아웃 화면. 비로그인 401. 30분마다 닫힘. 닫힐 때 경고·오류 로그가 없다

✅ 충족
- 테스트: `should show the signed out screen and stop reconnecting ...` (bell:428), `should reject the stream with 401 ...` (stream NotificationStreamIntegrationTest.java:246), `should limit a connection to 30 minutes ...` (:171), `should close the connection without warning or error logs ...` 로그인 유지(:182)·로그아웃(:198)
- 구현: NotificationStreams.java:44, :53, NotificationBell.tsx:54, useNotificationStream.ts:39-41, :62, SecurityConfig.java:70
- 근거: 비동기 제한 시간이 1,800,000ms다. 401 뒤 60초 동안 새 연결과 조회가 없다. 로그 단언이 비어 있지 않다는 것은 변이 5로 확인했다(두 경우 모두 실패)
- 뺀 경계(29분 59초): 시간은 컨테이너가 재고 코드는 값만 넘기므로 이유가 성립한다

### AC 7 — Given 받지 못하는 연결과 정상 연결, When 알림을 보내면, Then 정상은 바로, 막힌 연결은 25초 신호 두 번 전에 빠지고 더 보내지 않는다

✅ 충족
- 테스트: `should deliver at once to a healthy connection ...` (stream NotificationStreamsTest.java:108), `should drop a blocked connection by the second signal ...` (:128), `should send the first empty signal by itself within 25 seconds ...` (stream NginxNotificationStreamTest.java:183)
- 구현: `heartbeat()` (NotificationStreams.java:100-110), `Connection.send()`·`drain()` (:169, :180)
- 근거: 막힌 연결은 두 번째 신호에서 닫히고, 쌓여 있던 알림도 풀린 뒤에 보내지 않는다. 변이 3에서 실패했다

### AC 8 — Given Redis 발행 실패, When 알림을 만들면, Then 알림함에 남고 방송·채팅은 그대로. 다시 보면 숫자에 있다

✅ 충족
- 테스트: `should keep every created notification ...` (stream NotificationIntegrationTest.java:448), `should keep broadcast viewing and chat functional ...` (:467), bell:380
- 구현: `NotificationPublisher.publish()` (main NotificationPublisher.java:25), 커밋 뒤 호출 (main NotificationScheduler.java:43-49)
- 근거: 발행을 시도했음을 먼저 확인하고, 두 방송의 알림이 모두 안 읽은 목록에 있는지, 채널 조회 200, 채팅 `SENT`를 본다. 발행만 실패시키는 가짜 Redis다

### AC 9 — Given nginx를 거친 연결, When 70초 조용하다가 하나 오면, Then 바로 온다. 11번째는 429, 채팅은 10개까지

✅ 충족
- 테스트: `should keep the stream open for 70 quiet seconds ...` (stream NginxNotificationStreamTest.java:131), `should accept ten streams and reject the eleventh ...` (:146)
- 구현: infra/nginx/nginx.conf:24, :108-117
- 근거: 저장소의 nginx.conf와 실제 앱을 쓴다. 70초 뒤 2초 안에 도착한다. 10번째 200과 11번째 429, 알림 연결 10개를 연 채 채팅 10개를 모두 연다. 변이 2에서 11번째가 200이 되어 실패했다

### AC 10 — Given 알림 연결이 열려 있음, When 서버를 내리면, Then 먼저 닫힌다. 막혀도 알림 연결 때문에 5초를 넘기지 않는다

✅ 충족
- 테스트: `should close open connections and finish shutting down ...` (stream NotificationStreamIntegrationTest.java:259), `should finish shutting down within the five second budget ...` (:274), `should close a connection immediately when it opens while the server is stopping` (NotificationStreamsTest.java:177)
- 구현: `stop()` (NotificationStreams.java:135), backend/src/main/resources/application.yml:41
- 근거: 읽지 않는 실제 소켓에 12MB를 보내 막은 뒤 7초 안에 내려간다. 7초는 연결 5초와 앱 종료 시간을 합친 값이다. 이번 실행의 로그에는 "닫지 못한 알림 연결" 경고가 없었고, 종료 대기 시작부터 DB 연결 종료까지 0.02초였다. 즉 연결은 `stop()`의 5초 한도 안에 닫혔다. 변이 1에서는 37.1초가 걸려 실패했다

### AC 11 — Given OBS에 얹는 화면, When 알림이 오면, Then 연결도 안내도 없다

✅ 충족
- 테스트: `should open no stream and show no notice when an OBS overlay page is shown` (frontend/src/router.test.tsx:14)
- 구현: 헤더가 있는 틀 밖의 세 경로 (frontend/src/router.tsx:83-85)
- 근거: 세 경로를 실제 router로 열고 화면이 뜬 것(WebSocket 생성)을 기다린 뒤 `EventSource` 0개, 종·안내 없음을 본다

### 변이 검사

지정된 6개를 한 묶음으로 넣고 세 테스트 클래스를 한 번 돌렸다. 18개 중 7개가 실패했고 나머지 11개는 통과했다. 실패 7개는 아래 표가 전부다. 끝난 뒤 되돌리고 같은 테스트를 다시 돌려 모두 통과했다.

| # | 바꾼 것 | 실패한 테스트 |
| --- | --- | --- |
| 1 | application.yml:41 `5s` → `60s`(기본값) | finish shutting down within the five second budget(37,114ms, 기준 7,000ms) |
| 2 | nginx.conf:110 `limit_conn` 삭제 | accept ten streams and reject the eleventh(429여야 하는데 200) |
| 3 | NotificationStreams.java:103 조건을 `false`로 | drop a blocked connection by the second signal(2초 안에 닫히지 않음) |
| 4 | NotificationStreams.java:74 조건을 `false`로 | close a connection immediately when it opens while the server is stopping |
| 5 | NotificationStreams.java:53 `onTimeout` 삭제 | close the connection without warning — 로그인 유지, 로그아웃 둘 다(같은 장치) |
| 6 | NotificationStreamController.java:32 `@ExceptionHandler` 삭제 | leave no warning or error logs when the next signal finds ...(ERROR 로그) |

### 사용자가 건 조건

- PRD V8과 사양 7절: 어긋나는 것을 찾지 못했다. V8에 적히지 않은 추가는 `retry:3000`과 Tomcat 시간 두 줄이다. 뒤의 것은 V8이 "값은 구현할 때 확인"으로 남긴 자리이고 이 문서에 따로 승인받은 기록이 있다
- 테이블·마이그레이션 없음: 바뀐 파일 목록에 `db/migration`이 없다
- Redis 장애 뒤 구독: 서버가 뜰 때 한 번만 구독하고 연결이 드나들어도 바꾸지 않는다(main NotificationRedisConfig.java:15). 실제 Redis를 껐다 켠 뒤 열려 있던 연결과 새 연결이 모두 받는 테스트가 통과했다(NotificationStreamIntegrationTest.java:128)
- SecurityConfig: 바뀌지 않았다
- 테스트 약화: 기존 테스트의 변경은 준비 코드뿐이다. 지운 단언, `@Disabled`, `it.skip`이 없다
- 확인 안 함: "알림함 컨트롤러에 두면 400이 200으로 바뀐다"는 주장은 재현해 보지 않았다. 전체 테스트와 `verify`도 돌리지 않았다

### 요약

```
AC 11개 중 — ✅ 11 / ⚠️ 0 / ❌ 0
```

### 갭이 있는 AC에 대한 추가 시나리오 제안

없음

### 가짜 테스트 목록

AC를 맡은 가짜 테스트는 없다.

- (선택) stream NotificationStreamsTest.java:128 — 막힌 연결이 닫히고 더 보내지 않는 것은 보지만, 연결 목록에서 빠진 것은 직접 단언하지 않는다. `:163`처럼 `findRecipients`를 부르지 않는 것으로 조일 수 있다
- (선택) stream NotificationStreamIntegrationTest.java:298 — 7초 단언은 알림 연결이 쓴 시간과 나머지 종료 시간을 나누지 않는다. "닫지 못한 알림 연결" 경고가 없다는 단언을 더하면 5초 한도를 직접 본다

### 실행한 명령

```
1. git status --short; git diff --stat main...HEAD            → 시작할 때 깨끗함, 29개 파일 변경
2. cat·sed로 이 문서, PRD V8, 사양 7절, 구현과 테스트 읽기      → 위 근거의 줄 번호
3. git diff main...HEAD에서 단언 삭제·@Disabled·it.skip grep     → 해당 없음(import 한 줄만 걸림)
4. grep Matchers SecurityConfig.java; sed router.tsx            → 401 규칙 70줄, 오버레이 83-85줄
5. docker ps                                                    → 떠 있는 컨테이너 확인만, 건드리지 않음
6. sed로 변이 6개 적용 후 gradlew test --tests NotificationStreamsTest* NotificationStreamIntegrationTest* NginxNotificationStreamTest*
                                                                → 18개 중 7개 실패(예상한 것), 3분 2초
7. git checkout -- backend/src/main infra/nginx/nginx.conf; git status --short → 변이 없음
8. gradlew test --tests 위 세 클래스 + NotificationSchedulerTest* NotificationIntegrationTest*
                                                                → 61개 통과, 건너뜀 0, 2분 36초
9. grep graceful·닫지 못한 (Stop 테스트 결과 XML)               → 경고 없음, 종료 대기 뒤 0.02초
10. npx vitest run (훅·종·router·Header·StudioLayout 5개 파일)  → 54개 통과
11. git diff --name-only main...HEAD | grep -ciE "db/migration|SecurityConfig" → 0
```

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-25). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 범위 대조
- ✅ Redis Pub/Sub 채널 `notification:new`, 전용 수신 컨테이너 — backend/src/main/java/com/livestream/notification/NotificationRedisConfig.java, NotificationPublisher.java
- ✅ API `GET /api/me/notifications/stream` 추가 — backend/src/main/java/com/livestream/notification/NotificationStreamController.java, NotificationStreams.java
- ✅ 이벤트 내용과 조회 두 개(`findNew`, `findRecipients`) — backend/src/main/java/com/livestream/notification/NewNotification.java, NotificationMapper.java, backend/src/main/resources/mapper/notification/NotificationMapper.xml
- ✅ 만드는 작업에 발행 추가 — backend/src/main/java/com/livestream/notification/NotificationScheduler.java
- ✅ 종 부품과 연결 훅 — frontend/src/components/NotificationBell.tsx, NotificationBell.module.css, useNotificationStream.ts, frontend/src/api/notifications.ts
- ✅ 테스트용 가짜 연결(운영 코드에서 import하지 않는다) — frontend/src/components/fakeEventSource.ts
- ✅ 알림 연결 전용 경로와 IP당 10개 — infra/nginx/nginx.conf
- ✅ "가상 스레드" 값 — CLAUDE.md
- ✅ Tomcat 시간 두 줄(이슈 목록 밖이지만 사람이 시나리오 게이트에서 승인) — backend/src/main/resources/application.yml
- ✅ 저장 구조: 새 마이그레이션 없음 — backend/src/main/resources/db/migration
- ✅ 기존 테스트의 준비 코드만 수정(생성자 인자, `EventSource` 가짜, `QueryClientProvider`, `show`의 시작 경로). 바뀌거나 지워진 단언·이름·입력이 없다 — backend/src/test/java/com/livestream/notification/NotificationIntegrationTest.java, frontend/src/components/NotificationBell.test.tsx, frontend/src/components/Header.test.tsx, frontend/src/layouts/StudioLayout.test.tsx
목록에 있으나 바뀌지 않음:
- `SecurityConfig.java`와 공통 예외 처리(필요할 때만 고치기로 한 항목)

### 🔴 1 — 25초 신호가 알림 전달과 겹치면 멀쩡한 연결을 막힌 연결로 보고 닫고, 아직 안 보낸 알림을 버린다
- 위치: `backend/src/main/java/com/livestream/notification/NotificationStreams.java:103` (`:164`, `:176`, `:200`)
- 상황: 팔로워 여러 명이 붙어 있는 서버에서 새 알림을 나눠 보내는 중에 25초 신호가 돈다 → 전송이 방금 예약됐을 뿐인 정상 연결까지 목록에서 빠지고 닫힌다. 대기 중이던 알림은 지워진다. 그 회원의 화면에는 안내가 뜨지 않고, 숫자는 브라우저가 3초 뒤 다시 붙어 읽을 때까지 틀린다. 안내는 그 뒤에도 뜨지 않는다
- 근거: `send`는 가상 스레드를 띄우기 전에 `sending = true`로 바꾼다(`:176` 앞). 그래서 `isSending()`은 "막혔다"가 아니라 "보낼 것이 남았다"는 뜻이다. `heartbeat`는 이 값만 보고 `remove`와 `close`를 부르고, `close`의 `discard()`가 `pending`을 비운다. api 컨테이너는 `cpus: 1.0`(`compose.yml:44`)이라 가상 스레드를 실제로 돌리는 스레드가 하나로 잡힌다. 연결이 많을수록 뒤쪽 연결이 `sending = true`로 기다리는 시간이 길고, 신호가 그 사이에 들면 한꺼번에 여럿이 끊긴다. 자주 겹치지는 않지만 정상 연결이 알림을 잃는 경로다(AC 7 "정상 연결은 바로 받는다"). V8의 "앞 전송이 아직 끝나지 않았거나"를 글자 그대로 옮긴 결과지만, 그 문장은 「느린 연결」을 고르는 규칙이다
- 고칠 방향: 앞 신호 때부터 같은 전송이 계속 막혀 있을 때만 뺀다(예: 신호 때 진행 중인 전송을 기억해 다음 신호 때도 같은 전송이면 뺀다). Tomcat이 막힌 쓰기를 5초에 끝내므로 한 신호를 더 기다려도 쌓이지 않는다. 기존 `should drop a blocked connection by the second signal ...`은 그대로 통과해야 한다
- 제안 시나리오: - [ ] [예외] `NotificationStreams` — should keep the connection and deliver both notifications when one signal fires while the first is still being sent and the second is waiting, and the first then finishes
- 순서 만들기: `write()`를 래치로 멈춘 emitter를 등록하고 `onMessage(41)`, `onMessage(42)`, `heartbeat()`를 차례로 한 번씩 부른 뒤 래치를 푼다. 지금 코드는 42를 보내지 않고 `completed`가 된다

### 🔴 2 — 연결이 열린 직후 안 읽은 것을 한 번 못 읽으면, 연결이 살아 있는 동안(최대 30분) 숫자가 틀린 채로 남는다
- 위치: `frontend/src/components/useNotificationStream.ts:39`, `frontend/src/components/NotificationBell.tsx:52`
- 상황: 안 읽은 알림이 5개인 회원이 탭으로 돌아온다. 연결은 열렸는데 바로 뒤의 안 읽은 것 조회가 한 번 실패한다(nginx의 429, Redis가 잠깐 끊겼을 때의 503, 네트워크 전환) → 숫자가 사라지고 다시 읽지 않는다. 그 상태에서 새 알림이 오면 종에 "1"이 보인다(실제는 6). 탭을 가렸다 돌아오거나, 알림함을 열거나, 30분 뒤 다시 붙을 때까지 그대로다
- 근거: `open` 처리의 `catch`는 401만 다루고 다른 실패는 버린다(`:39`부터). 연결이 열려 있어 `error`도 `scheduleRetry`도 불리지 않는다. `readUnread`는 실패하면 알던 숫자를 지우고 그사이 온 것만 남기며(`:52`), `receive`는 그 빈 집합에 새 ID를 더한다(`:76`). V7의 "못 읽으면 숫자만 보이지 않는다"는 지켜지지만 틀린 숫자 "1"은 그 규칙에도 없고, AC 5·사양 7절의 "다시 연결되면 숫자가 맞춰진다"에 어긋난다. 이번 변경 전에는 연결로 더하는 숫자가 없어 틀린 숫자가 보이는 경로는 없었다
- 고칠 방향: 열린 뒤의 조회가 401이 아닌 이유로 실패하면 이미 있는 다시 열기 경로(간격을 늘려 먼저 읽고, 성공하면 연다)로 보낸다
- 제안 시나리오: - [ ] [예외] `useNotificationStream` — should read unread notifications again after the retry delay when the lookup right after the stream opens fails without a 401
- 순서 만들기: `readUnread`를 첫 번째만 실패하게 하고 연결을 연 뒤, 가짜 시계를 최대 2초 넘겨 두 번째 조회가 불리는지 본다. 연결에서 `error`를 내지 않아야 한다

### 🟡 1 — 로그아웃한 화면으로 바꾸는 규칙이 두 곳에 복사됐다
- 위치: `frontend/src/components/NotificationBell.tsx:55`, `frontend/src/components/Header.tsx:49`
- 어긋난 규칙: 이번 변경이 만든 중복. 무엇을 비우고 무엇을 남길지(`channel` 제외)가 같은 조건문으로 두 번 적혀 있고, 주석이 "Header의 로그아웃과 같다"고 말로만 묶는다. 한쪽만 바뀌면 로그인이 풀린 회원의 값이 다음 회원에게 보일 수 있다
- 바꿀 방향: 비우는 함수 하나를 두고 두 곳에서 부른다

### ⚪ 1 — `.notice`의 `z-index: 30`은 헤더 안에서만 통한다
- `frontend/src/components/NotificationBell.module.css:37`. 헤더가 `position: sticky; z-index: 10`이라 안내는 페이지에서 10으로 겹친다. 좁은 화면에서 펼친 사이드바(15·20)와 스튜디오 채팅 메뉴(20)가 안내를 덮는다. "모달(40)보다 아래"라는 주석의 결과는 맞고 데이터에는 영향이 없다

### ⚪ 2 — 다시 여는 간격 세 상수가 `useChat.ts`와 똑같이 한 번 더 적혔다
- `frontend/src/components/useNotificationStream.ts:6`. V8이 "`useChat.ts`와 같은 간격"으로 정했다. 더하는 시간까지 30초로 자르는 계산은 서로 달라 값만 같다

### 앞 agent의 주장에 대한 판단
- 컨트롤러 분리: 타당하다. `@ExceptionHandler`는 원인 예외까지 맞춰 보고 컨트롤러 안의 것이 먼저 잡히므로, 깨진 JSON(원인이 `IOException`)이 알림함에서 200으로 바뀔 수 있다. 읽어서 판단했고 재현하지 않았다
- `retry:3000`: 타당하다. V8과 부딪히지 않는다
- `connection-timeout: 5s`: 다른 경로를 틀리게 만드는 입력을 찾지 못했다. nginx가 요청과 응답을 모아 주고받고, 쉬는 연결은 `keep-alive-timeout: 60s`가 지킨다
- Redis 장애(310afd9, fd4c509): 같은 결함이 없다. 310afd9는 연결이 드나들 때 구독을 바꾸다 어긋난 것인데, 알림은 서버가 뜰 때 한 번만 구독하고 연결이 빠질 때 Redis를 부르지 않는다. fd4c509의 빠른 실패(503)는 화면의 다시 열기 경로로 이어진다. 다만 연결이 이미 열린 뒤의 503은 🔴 2다
- V8·사양 7절과 어긋난 것: 🔴 2 말고는 찾지 못했다

요약: 🔴 2 / 🟡 1 / ⚪ 2 · 범위 ❌ 0

### 판단하지 않은 것
- 안내가 방송 화면의 채팅 입력 자리를 5초 덮는 것 — V8이 정한 자리라 결함으로 보지 않았다
- 서버를 다시 띄울 때 모든 화면이 3초 뒤 한꺼번에 다시 붙는 부하 — 다시 붙기를 브라우저에 맡긴 것은 V8의 결정이고 측정은 배포 후다
- 앱이 뜰 때 Redis가 꺼져 있으면 구독이 예외를 내는 것 — 문서 「실측」에 이미 적혀 있고 세션 저장소도 같은 때 실패한다
- 로그아웃한 회원의 연결이 닫힐 때 오류가 없다는 주장 — 테스트가 있다는 것만 확인했다. 왜 재현되지 않는지는 확인 안 함
- AC 충족, 비밀값·의존성·개인정보 — `harness:ac-verifier`와 `/harness:security-review`의 몫이다

### 실행한 명령 목록
1. `git status --short`, `git log main..HEAD`, `git diff main...HEAD --stat` — 범위 확인. 29개 파일, 작업 폴더는 깨끗함
2. `git diff main...HEAD -- backend/src/main infra CLAUDE.md`, `-- frontend/src` — 운영 코드 변경 읽기
3. `sed`·`cat`으로 이 문서, PRD V7·V8, 사양 7절, `docs/conventions.md` 읽기 — 대조 기준
4. `git show 310afd9 fd4c509 -- backend/src/main` — 앞선 Redis 장애 결함의 원인 확인
5. `cat`으로 알림·채팅·보안 설정·`application.yml`·`nginx.conf`·`Header.tsx`·`StudioLayout.tsx`·`useChat.ts` 읽기 — 주변 코드
6. `git diff main...HEAD`로 기존 테스트 4개와 `NotificationSchedulerTest` 읽기, 새 스트림·훅 테스트 `cat` — 준비 코드만 바뀌었고, 두 🔴를 짚는 테스트가 없음
7. `git diff --diff-filter=M ... | grep '^-[^-]'` — 기존 테스트에서 지운 줄은 import와 준비 코드 7줄뿐
8. `git diff main...HEAD | grep -nE '^\+.*(@Disabled|it\.skip|test\.skip|assumeTrue)'` — 이 문서의 글 2줄만 걸림
9. `git diff --name-only main...HEAD | grep -E 'db/migration|SecurityConfig|GlobalExceptionHandler'` — 결과 없음
10. `javap -p -c`로 spring-webmvc 6.2.19의 `ResponseBodyEmitter` — 보내기와 닫기가 같은 `ReentrantLock`을 쓴다. 막힌 닫기가 다른 가상 스레드를 붙잡지 않는다
11. `grep -rn z-index`, `grep -n cpus compose.yml`, `grep -rn RedisMessageListenerContainer backend/src/main` — ⚪ 1과 🔴 1의 근거, 채팅은 `@Qualifier`로 자기 컨테이너만 받는다
테스트는 돌리지 않았다. 두 🔴는 코드를 읽어 찾은 것이고 실행해서 재현하지 않았다

### 결함 처리

2026-12-25 사용자가 둘 다 고치기로 정했다. V8 「느린 연결」의 문장도 함께 고쳤다.

- 🔴 1: 고침 — 25초 신호 때 "앞 신호 뒤로 끝난 전송이 없는데 아직 보내는 중"인 연결만 뺀다. 42를 보내지 않아 실패하는 것을 본 뒤 고쳤다. 막힌 연결 판정을 바꿨으므로 그 조건을 `false`로 두고 돌려 `should drop a blocked connection by the second signal ...`이 실패하는 것을 확인하고 되돌렸다
- 🔴 2: 고침 — 열린 뒤의 조회가 401이 아닌 이유로 실패하면 연결을 닫고 다시 열기 경로로 보낸다. 다시 읽지 않아 실패하는 것(조회 1번, 기대 3번)을 본 뒤 고쳤다
- 남긴 것: 알림함을 연 채 온 알림의 읽음 처리와 그 뒤의 숫자 조회가 둘 다 실패하면, 다음에 다시 읽을 때까지 숫자가 틀릴 수 있다

두 결함 모두 저장된 데이터가 어긋나는 것이 아니어서 재리뷰하지 않았다.

실행 결과: 알림 패키지 63개 중 62개 통과, 화면 192개 통과. 실패한 하나는 `NotificationMigrationTest`의 `should enable existing follows from migration time when upgrading from V30`(`:51`, 기대 1, 실제 0)이고, 이 브랜치가 바꾸지 않은 코드다. 이어서 세 번 따로 돌렸을 때는 모두 통과했다. 이 테스트는 DB 시각이 뒤로 가지 않는다고 가정한다. 실패 뒤 새 컨테이너에서 80초를 재 보니 Docker의 시계가 0.6~1.5초씩 네 번 뒤로 갔다. 이것이 원인으로 보이지만 실패한 순간의 시계를 잰 것은 아니다.

## 리팩터

- **고친 것:** 없음
- **손대지 않은 것:** 코드 리뷰 🟡 1. 중복이 두 번째이고(세 번째부터 뽑는다), 합치려면 이번 이슈가 바꾸지 않은 `Header.tsx`를 고쳐야 한다. 장부에 남겼다
- **테스트:** 코드를 바꾸지 않아 다시 돌리지 않았다

## 보안 점검

2026-12-25. security-scope가 로그와 설정 변경 6곳을 짚어 스캔했다. 🔴 0 / 🟡 0 / ⚪ 2.

- 타입 검사: 백엔드 컴파일과 `tsc -b` 통과
- 의존성: npm 0건, Trivy 0건(예외 대장에 있는 것 제외). 이 브랜치는 의존성을 바꾸지 않았다
- 비밀값: `srcGlobs`에서 걸린 것 없음. 이 브랜치가 커밋한 `.env` 없음
- 로그: 새 로그 네 줄에는 방송 번호, 연결 수, 예외만 남는다. 회원 번호·이메일·세션은 없다
- 권한: 스트림은 로그인을 요구하고(비로그인 401), 받을 회원은 서버가 DB에서 고른다. 요청에서 회원 번호를 받지 않는다. `SecurityConfig`는 바뀌지 않았다

⚪ 무시 가능
- CVE-2026-59313(spring-webmvc 6.2.19, CRITICAL, SSE 응답이 깨짐): 대장에 "#176의 SSE 도입 전 재판단"으로 적혀 있어 다시 판단했다. Trivy에 실린 설명은 함수형 라우팅의 SSE만 해당한다고 적는다. 이 이슈는 애너테이션 컨트롤러의 `SseEmitter`를 쓰고, 보내는 내용은 줄바꿈이 이스케이프된 JSON 한 줄이다. 대장의 이유를 고쳤다. Spring의 수정 커밋은 읽지 않았다
- CVE-2026-47890(spring-webmvc 6.2.19, CRITICAL, 뷰 조각을 SSE로 보낼 때): 뷰 조각을 보내지 않으므로 대장의 이유가 그대로 맞다

예외 대장은 13건이다(3건을 넘으면 알리는 규칙). 모두 2027-03-10에 재검토한다.

전체 검증 기록: 첫 실행은 백엔드 1,487개가 통과했고 화면 639개 중 3개가 실패했다(`StudioDonationsPage`, 가짜 `EventSource` 없음). 준비 코드를 고치고 처음부터 다시 돌려 통과했다. 두 번째 실행에서 화면 639개는 다시 돌았고, 백엔드 테스트는 입력이 그대로라 Gradle이 첫 실행 결과를 다시 썼다. 앞서 한 번 실패한 `NotificationMigrationTest`는 첫 실행에서 통과했다.

전체 검증: {verify} 통과, 코드 지문 f760d5b89d3b9d0d07739fcce130adef65a5ef66

## 🟡 처리

- 코드 리뷰 🟡 1: 장부
