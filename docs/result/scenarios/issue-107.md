# 이슈 #107 — 시청자 수는 영상을 받아 가는 세션만 센다

> GitHub: https://github.com/kimgyuhyun/live-streaming-project/issues/107
> PRD: `docs/result/prd/viewer.md`
> 담당: 미지정
> 상태: 시나리오 승인

---

## 시그니처

### 관련 ADR

- 확정 사양 7절과 viewer V1(2026-12-03 변경)에 따라 새 세션과 바이트가 증가한 세션을 센다. 세션 선정 뒤 같은 IP·경로당 최대 5개로 제한한다. `app.viewer.max-sessions-per-ip` 설정을 사용한다.
- Redis 해시(필드와 값의 묶음) `viewers:bytes`는 직전 성공 회차의 세션 ID와 누적 전송 바이트를 보관한다. 이번 세션 전체를 같은 판 번호를 사용하는 `viewers:bytes:{판}`에 2분 만료와 함께 쓴 뒤 `RENAME`으로 교체한다. 세션이 없으면 `viewers:bytes`를 지운다.
- 기존 `ViewerSnapshot.write`에 바이트 맵을 전달하면 집계는 세션을 선택하고 `ViewerSnapshot`은 키와 판 번호를 함께 관리한다.
- [구현 전 확인 기록](https://github.com/kimgyuhyun/live-streaming-project/issues/107#issuecomment-7365075639)에서 재생 중 4초 간격 6구간과 일시정지 중 8구간에 바이트가 늘었다. hls.js 경로에서는 영상의 `pause`에서 로딩을 멈추고 `play`에서 재개한다. 영상 이벤트를 받으면 버튼·스페이스·영상 클릭·브라우저 재생 제어가 같은 규칙을 거친다.

### 타입

```java
// com.livestream.broadcast
class MediaMtxClient {
    record HlsSession(String id, String path, String remoteAddr, long outboundBytes) {}
    List<HlsSession> findHlsSessions();
}

class ViewerCounter {
    void aggregate();
}

class ViewerSnapshot {
    boolean tryLock(String ownerToken);
    Map<String, Long> readSessionBytes();
    boolean write(String ownerToken, List<LiveBroadcast> live, Map<Long, Long> countsByBroadcastId,
                  Map<String, Long> sessionBytes);
}
```

- `findHlsSessions`는 마지막 페이지까지 읽는다. `aggregate`는 잠금을 잡은 후 세션 목록과 지난 바이트를 읽고, 방송별 시청자 수와 이번 세션 전체의 ID → 바이트를 `write`에 전달한다. IP는 집계 중 메모리에서 사용한다.
- `readSessionBytes`는 해시가 없으면 빈 맵을 반환한다. 바이트 키 이름은 `ViewerSnapshot`에서 관리한다.

### 에러 케이스

| 상황 | 처리 |
| --- | --- |
| 다른 서버가 회차 잠금을 보유함 | 집계를 건너뛴다. |
| MediaMTX 호출이 `RestClientException`으로 실패함 | 예외 타입을 기존 경고 로그에 기록하고 회차를 건너뛴다. 다음 회차는 마지막으로 성공한 판과 바이트를 이어받는다. |

### 컴포넌트 Props

```typescript
type PlayerProps = {
  src: string
  theater?: boolean
  onToggleTheater?: () => void
  onPlaybackChange?: () => void
}

export function HlsPlayer(props: PlayerProps): ReactElement
```

영상의 `pause`에서 `hls.stopLoad()`, 다시 `play`가 발생하면 `hls.startLoad()`를 부른다. 네이티브 HLS 지원 브라우저는 기존 `video.src` 경로로 재생한다.

### 이 이슈에서 만들지 않는 것

- 하트비트(화면이 주기적으로 보내는 시청 신호), k6 부하 측정


---

## 테스트 시나리오

체크박스는 이번에 추가하는 테스트다. 아래 표의 기존 테스트는 같은 이름과 단언을 유지한다. MediaMTX 테스트 응답의 ID와 누적 바이트를 회차별로 지정한다. IP는 문서 예시용 주소를 쓴다.

### 정상

- [x] [정상] `MediaMtxClient.findHlsSessions` — should read session id and long outbound bytes from every session page
- [x] [정상] `ViewerCounter.aggregate` — should count one viewer when a refresh leaves an unchanged session and creates a new one on the same IP
- [x] [정상] `ViewerCounter.aggregate` — should count both a session that gains one byte and a first-seen session
- [x] [정상] `ViewerCountIntegration` — should publish the same round counts when two counters alternate over the same history as one counter
- [x] [정상] `ViewerCountIntegration` — should replace session history with all current session ids and byte totals including uncounted sessions
- [x] [정상] `HlsPlayer` — should stop loading when the video is paused
- [x] [정상] `HlsPlayer` — should restart loading when the video resumes after a pause

### 경계

- [x] [경계] `ViewerCounter.aggregate` — should count zero when the only session has unchanged outbound bytes
- [x] [경계] `ViewerCounter.aggregate` — should count zero when an existing session has one fewer outbound byte than before
- [x] [경계] `ViewerCountIntegration` — should count all first-seen sessions even at zero bytes when session history is missing
- [x] [경계] `ViewerCountIntegration` — should remove session history when the MediaMTX session list is empty
- [x] [경계] `ViewerCountIntegration` — should renew the two-minute session history expiry when replacing the previous history
- [x] [경계] `ViewerCounter.aggregate` — should count four when four sessions gained bytes and three others from the same IP did not
- [x] [경계] `ViewerCounter.aggregate` — should count five when six sessions gained bytes and three others from the same IP did not

### 예외

- [x] [예외] `ViewerCountIntegration` — should preserve session history when MediaMTX fails on a later page
- [x] [예외] `ViewerCountIntegration` — should count only the session that gained bytes since the last successful round after MediaMTX recovers

### 10초 기준 보완

- [x] [경계] `ViewerCountIntegration` — should preserve the newer snapshot when an expired round tries to publish
- [x] [경계] `ViewerCountIntegration` — should hold the round lock for at most 2 seconds
- [x] [정상] `ViewerCountScheduler.run` — should schedule viewer aggregation every three seconds
- [x] [정상] `ChannelPage` — should refresh the first live viewer count within ten seconds with only one extra request
- [x] [정상] `ChannelPage` — should refresh the viewer count within ten seconds of the latest playback change
- [x] [경계] `ChannelPage` — should cancel the extra viewer count refresh when the channel page unmounts

집계는 3초 주기이며 최대 2초 동안 Redis 소유권을 얻은 작업만 판과 세션 바이트를 함께 공개한다. 로컬 채널 진입과 영상 재생 상태 전환에는 기존 5초 주기 외에 해당 탭의 채널 조회를 한 번 예약한다. 첫 자동 재생에는 진입 예약을 사용하고, 연속 전환은 마지막 전환의 예약으로 바꾼다.

### 리뷰 후 추가

- [x] [예외] `BroadcastListIntegration` — should fall back to the current snapshot when a paused round expires, a second round publishes, and the rejected snapshot is requested after the paused round resumes

---

## 기존 구현으로 이미 동작하는 시나리오

| 시나리오 (체크박스 문장 그대로) | 구현 위치 | 들어온 이슈와 기존 테스트 |
| --- | --- | --- |
| [경계] `ViewerCounter.aggregate` — should write A=5 when one IP has exactly 5 sessions on channel A | `backend/src/main/java/com/livestream/broadcast/ViewerCounter.java:60` | #40, `backend/src/test/java/com/livestream/broadcast/ViewerCounterTest.java:195` |
| [경계] `ViewerCountIntegration` — should store A=5 and B=5 in the current snapshot when one IP has 5 sessions on live A and 5 on live B | `backend/src/main/java/com/livestream/broadcast/ViewerCounter.java:60` | #40, `backend/src/test/java/com/livestream/broadcast/ViewerCountIntegrationTest.java:428` |
| [정상] `ViewerCountIntegration` — should leave no viewer IP in any Redis key or value after aggregating | `backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java:46` | #40, `backend/src/test/java/com/livestream/broadcast/ViewerCountIntegrationTest.java:444` |
| [정상] `ViewerCountIntegration` — should leave no viewer IP in the log after aggregating | `backend/src/main/java/com/livestream/broadcast/ViewerCounter.java:44,54` | #40, `backend/src/test/java/com/livestream/broadcast/ViewerCountIntegrationTest.java:456` |
| [예외] `ViewerCountIntegration` — should keep viewerCount of the previous snapshot when MediaMTX fails in the next round | `backend/src/main/java/com/livestream/broadcast/ViewerCounter.java:42` | #39, `backend/src/test/java/com/livestream/broadcast/ViewerCountIntegrationTest.java:398` |
| [경계] `ViewerCountIntegration` — should not read the session list again when a second counter runs before the lock expires | `backend/src/main/java/com/livestream/broadcast/ViewerCounter.java:36` | #39, `backend/src/test/java/com/livestream/broadcast/ViewerCountIntegrationTest.java:321` |

---

## AC 대조

| AC | 확인 방법 | 커버하는 시나리오 · 근거 |
| --- | --- | --- |
| 1. 새로고침으로 동일 IP에 새 세션이 생기고 이전 세션이 그대로면 1명 | 테스트 | should count one viewer when a refresh leaves an unchanged session and creates a new one on the same IP. 1,000은 예시값이다. |
| 2. 나간 세션은 바이트가 늘지 않은 첫 회차에 빠짐 | 테스트 + 수동 확인 | 비교의 직전·정확히 같음·직후는 should count zero when an existing session has one fewer outbound byte than before, should count zero when the only session has unchanged outbound bytes, should count both a session that gains one byte and a first-seen session에서 각각 확인한다. 10초 이내 반영은 아래 수동 확인에서 시간을 잰다. |
| 3. 증가한 세션과 처음 보는 세션을 모두 셈 | 테스트 | should count both a session that gains one byte and a first-seen session. 기존 세션은 +1바이트를, 새 세션은 기준값 없이 센다. |
| 4. 서버 두 대가 회차를 번갈아 맡아도 결과가 한 대와 같음 | 테스트 | should publish the same round counts when two counters alternate over the same history as one counter. 서로 다른 `ViewerSnapshot`을 쓰는 두 카운터가 Redis를 공유한다. 1대와 2대는 같은 세션 목록을 입력으로 쓴다. |
| 5. 이번 목록에서 사라진 세션은 바이트 해시에서 제거됨 | 테스트 | should replace session history with all current session ids and byte totals including uncounted sessions. 사라진 ID가 빠지고, 증가하지 않거나 방송 수에 포함되지 않은 이번 세션도 해시에 들어간다. |
| 6. 해시가 없으면 모든 세션을 처음 보는 것으로 셈 | 테스트 | should count all first-seen sessions even at zero bytes when session history is missing. 해시 부재를 만들고, 0바이트도 세는지 본다. |
| 7. MediaMTX 한 회차 실패 후 증가한 세션은 다음 회차에 셈 | 테스트 | should keep viewerCount of the previous snapshot when MediaMTX fails in the next round. should preserve session history when MediaMTX fails on a later page. should count only the session that gained bytes since the last successful round after MediaMTX recovers. 복구 때는 세션 두 개 중 하나만 바이트를 늘려, 기존 기준이 사라져 둘 다 세거나 두 세션을 놓치는 경우를 구분한다. |
| 8. 같은 IP의 증가 6개와 비증가 3개 중 5개를 셈 | 테스트 | should count four when four sessions gained bytes and three others from the same IP did not, should write A=5 when one IP has exactly 5 sessions on channel A, should count five when six sessions gained bytes and three others from the same IP did not로 한도 직전·정확히·직후를 확인한다. 새 테스트에는 증가하지 않은 세션을 목록 앞에 두어 한도를 먼저 적용하면 실패하도록 한다. 경로별 한도는 should store A=5 and B=5 in the current snapshot when one IP has 5 sessions on live A and 5 on live B에서 확인한다. |
| 9. Redis와 로그에 시청자 IP가 남지 않음 | 테스트 | should leave no viewer IP in any Redis key or value after aggregating. should leave no viewer IP in the log after aggregating. Redis 검사는 해시 필드와 값을 포함하고, 로그 검사는 집계 로그가 실제 찍혔는지도 확인한다. |
| 10. 실제 방송 화면 새로고침 후 10초 이내 1명, 닫으면 10초 이내 1명 감소 | 수동 확인 | 아래 수동 확인에서 동작 시각과 API·화면의 숫자가 바뀐 시간을 기록한다. 브라우저가 실제 세션을 만들고 닫는 과정과 5초 집계가 영향을 준다. |
| 11. 실제 방송 화면 일시정지 후 10초 이내 1명 감소, 다시 재생 후 10초 이내 재집계 | 테스트 + 수동 확인 | 로딩 제어는 should stop loading when the video is paused, should restart loading when the video resumes after a pause에서 검증한다. 실제 전송 중단과 반영 시간은 아래 수동 확인에서 기록한다. |

**커버리지:** AC 11개 / 시나리오 22개(신규 16개, 기존 6개) / 미커버 0개 / 테스트 아닌 확인 3개(AC 2·10·11에 수동 확인 포함)

### AC 밖에서 보강한 요구사항

- 네 필드 매핑과 페이지 누락 방지는 should read session id and long outbound bytes from every session page에서 검증한다. 바이트가 Java `int` 범위보다 큰 값도 포함한다.
- 빈 목록과 2분 만료 갱신은 이슈 본문과 PRD V1에 명시되어 있다. Redis에 이미 남아 있는 해시의 만료를 짧게 설정한 뒤 새 회차가 만료를 2분으로 갱신하는지 본다. 실제 시간을 2분 기다리는 경계는 생략하고 Redis가 반환하는 만료 시간을 확인한다. 만료와 같은 키 부재는 AC 6에서 따로 검증한다.

## 수동 확인

구현 전 재생·일시정지 실측은 [이슈 코멘트](https://github.com/kimgyuhyun/live-streaming-project/issues/107#issuecomment-7365075639)에 있다. 구현 이후 수동 확인은 워크트리 코드로 기존 로컬 Docker 스택의 API 두 인스턴스와 nginx를 다시 빌드한 다음 진행한다.

1. Chromium의 별도 컨텍스트로 데모 방송을 열어 한 탭만 재생한다. 제어용 탭을 추가로 재생하지 않고 채널 조회 API와 화면 숫자를 관측한다.
2. 새로고침 직후부터 API·화면이 1명으로 돌아오는 시각을 기록한다. 닫기 전에는 1명을 확인하고 닫은 시각부터 API가 0명이 되는 시각을 기록한다.
3. 다시 열어 1명을 확인한다. 일시정지 직후부터 API·화면이 0명이 되는 시각과, 다시 재생한 뒤 API·화면이 1명이 되는 시각을 기록한다. 시청 세션의 바이트도 함께 읽어 영상 전송과 집계·화면 갱신을 구분한다.
4. 결과에는 동작 시각(KST), 반영 시각과 경과 시간을 적는다. 10초 이내인지 각 동작별로 판정한다.

### 실행 결과 (2026-12-03 KST)

커밋 `2578bd3`, MediaMTX 1.21.4, hls.js 1.7.4에서 데모 채널 62(방송 ID 61)를 확인했다. 기존 `live-streaming` 스택에서 `api-1`, `api-2`, `nginx`만 워크트리 코드로 빌드했다. DB·Redis·MediaMTX를 유지하고, 각 동작은 Chromium 시청 세션 하나씩으로 확인했다.

#### 첫 번째 확인

| 동작과 목표 | 동작 시각 | 채널 API 반영(경과) | 화면 반영(경과) |
| --- | --- | --- | --- |
| 새로고침 후 1명 | 11:40:18.961 | 11:40:27.970 (9.01초) | 11:40:29.973 (11.01초) |
| 탭 닫은 뒤 0명 | 11:40:33.097 | 11:40:46.101 (13.00초) | — |
| 일시정지 후 0명 | 11:40:52.811 | 11:41:00.812 (8.00초) | 11:41:02.821 (10.01초) |
| 다시 재생 후 1명 | 11:41:06.950 | 11:41:13.951 (7.00초) | 11:41:17.957 (11.01초) |

1초 간격으로 관측했다. 일시정지 후 같은 MediaMTX 세션의 `outboundBytes`가 208,970에서 멈췄고, 재생 후 첫 표본에서 213,806으로 증가했다.

#### 두 번째 확인

| 동작과 목표 | 동작 시각 | Redis 판 반영(경과) | 채널 API 반영(경과) | 화면 반영(경과) |
| --- | --- | --- | --- | --- |
| 새로고침 후 1명 | 11:42:00.821 | 11:42:12.830 (12.01초) | 11:42:13.576 (12.76초) | 11:42:16.075 (15.25초) |
| 탭 닫은 뒤 0명 | 11:42:16.968 | 11:42:22.968 (6.00초) | 11:42:22.719 (5.75초) | — |
| 일시정지 후 0명 | 11:42:38.729 | 11:42:45.733 (7.00초) | 11:42:47.001 (8.27초) | 11:42:48.481 (9.75초) |
| 다시 재생 후 1명 | 11:42:54.861 | 11:43:03.877 (9.02초) | 11:43:03.877 (9.02초) | 11:43:08.616 (13.75초) |

API·화면은 250ms, Redis·MediaMTX는 1초 간격으로 표본을 읽었다. 두 번째 닫기에서 API를 먼저 관측한 시각은 각 표본의 차이 안에 있다. 새로고침 후 10초 안에 1명이 보였다가 다시 2명으로 올라간 경우는 안정적으로 1명이 된 첫 시각을 기록했다.

- 탭 닫기 후 첫 번째 API 반영은 13.00초였다. 두 번째 새로고침 후에는 Redis 판, API, 화면이 모두 10초를 넘겨 1명으로 돌아왔다.
- 일시정지 후 API는 두 회차 모두 10초 이내였다. 화면은 첫 회차에서 1초 표본상 10.01초, 두 번째 회차에서 9.75초였다. 재생 재개 후 API는 두 회차 모두 10초 이내였고, 화면은 각각 11.01초와 13.75초였다.
- 성공한 집계의 로그 간격이 7.75초(11:40:36.618 → 11:40:44.368), 7.73초(11:41:59.780 → 11:42:07.513)인 구간이 있었다. 간격이 길어진 원인은 확인하지 못했다. 두 실행에서 AC 2·10·11의 10초 기준을 일부 넘겼다.

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 후속 페이지에서 조회가 실패했을 때 앞 페이지 결과만 다음 회차의 기준이 됨 | 시나리오 | [예외] `ViewerCountIntegration` — should preserve session history when MediaMTX fails on a later page |
| 두 서버가 동시에 집계를 시작함 | 이미 막힘 | [경계] `ViewerCountIntegration` — should not read the session list again when a second counter runs before the lock expires. 2초 잠금과 조기 반환을 검증한다. 잠금이 만료됐다가 재개된 작업의 순위 공개는 리뷰 후 추가 시나리오에서 검증한다. |
| 이번 세션이 없거나 이전 해시가 만료된 뒤에도 지난 값을 사용함 | 시나리오 | [경계] `ViewerCountIntegration` — should remove session history when the MediaMTX session list is empty<br>[경계] `ViewerCountIntegration` — should renew the two-minute session history expiry when replacing the previous history<br>[경계] `ViewerCountIntegration` — should count all first-seen sessions even at zero bytes when session history is missing |
| 브라우저가 재생을 멈췄지만 요청이 계속 발생함 | 시나리오 | [정상] `HlsPlayer` — should stop loading when the video is paused 및 실제 방송 수동 확인 |

## Red 기록

- 시나리오 16개를 테스트로 옮겼다. MediaMTX 1개, ViewerCounter 6개, 플레이어 2개는 하나씩 실행했다. Redis·Oracle 통합 신규 7개는 컨테이너 기동 시간을 고려해 파일 단위로 실행했다.
- Java 신규 14개가 `UnsupportedOperationException: not implemented`에 닿아 실패했다. 플레이어 신규 2개는 호출이 각각 1회 필요했으나 0회여서 실패했다.
- 전체 백엔드에서 834개를 실행해 42개 실패(신규 14개, 집계 stub을 경유한 기존 28개)했다. 전체 프런트엔드는 275개를 실행해 신규 2개가 실패하고 273개가 통과했다. 두 러너 종료 코드는 각각 1이었다.
- 변경 전 전체 및 단독 실행에서 실패했던 `NginxChannelCacheTest.java:220`은 이 실행에서 통과했다.
- `check-scenarios.mjs 107 main` 결과는 시나리오 16개, 신규 테스트 16개, 불일치 0개다.
- stub은 `MediaMtxClient.HlsSession`의 새 필드 접근자, `ViewerCounter`의 새 집계 경로와 `ViewerSnapshot.readSessionBytes`에 둔다. `ViewerSnapshot.write`에 승인된 새 인자를 추가했고 기존 판 쓰기 로직을 사용한다. 기존 테스트의 호출부와 세션 fixture를 새 시그니처에 맞췄다.

### 기존 구현으로 통과

선언한 6개 중 이 단계에서 통과한 항목은 없다.

### 선언했지만 실패

선언한 6개 모두 설정한 판을 만들거나 집계 결과를 읽기 전에 `ViewerCounter`의 새 집계 stub에 닿았다. 이 단계에서는 일반 Red 실패로 계산했다.

### Red에서 고친 테스트

없음.

## Green 기록

- 새 세션과 바이트가 증가한 세션을 고른 뒤 기존 경로·IP별 한도를 적용한다. Redis의 이전 해시가 없으면 모든 세션을 처음 보는 것으로 센다.
- 이번 회차의 모든 세션 ID와 누적 바이트를 임시 해시에 쓴다. 만료를 2분으로 설정하고, Redis에서 `RENAME`과 현재 판 포인터 갱신을 함께 실행한다. 빈 목록에서는 기존 해시를 삭제한다.
- 영상의 일시정지 이벤트에서 hls.js 로딩을 멈추고, 이후 재생 이벤트에서 재개한다.
- 대상 검증은 MediaMTX 클라이언트 13개, 집계 단위 19개, 시청 집계 통합 25개, 방송 목록 통합 14개, 플레이어 9개가 모두 통과했다. 기존의 수용 기준 회귀 테스트 6개도 통과했다.
- `>`를 `>=`로 바꾸면 동일 바이트 테스트가, `RENAME`을 제거하면 세션 이력 교체 테스트가 각각 단언 실패했다. 원복 후 전체 백엔드 834개와 프런트엔드 36파일·275개가 모두 통과했다. 변경 전 실행에서 실패했던 nginx 캐시 테스트도 통과했다.
- Red 커밋 이후 테스트 파일 변경 없이, 시나리오 16개와 신규 테스트 이름 16개의 불일치가 0개임을 확인했다. `coverage` 명령이 설정되지 않아 커버리지 수치는 측정하지 않았다.

---

## AC 검증

> `harness:ac-verifier` 출력 원문 (2026-12-03). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### AC 1 — 새로고침으로 같은 IP에 새 세션이 생기고 이전 세션이 그대로면 1명

✅ 충족
- 테스트: `should count one viewer when a refresh leaves an unchanged session and creates a new one on the same IP` (`ViewerCounterTest.java:184`)
- 구현: `ViewerCounter.aggregate()` (`ViewerCounter.java:47–65`)
- 근거: 기존 s1은 1,000에서 그대로이고 같은 IP의 s2가 처음 등장한다. 집계가 전달한 방송별 결과를 1로 단언한다.

### AC 2 — 나간 세션은 바이트가 늘지 않은 첫 집계에서 10초 안에 빠짐

⚠️ 부분 충족
- 테스트: `ViewerCounterTest.java:194–216`의 +1, 0, −1바이트 경계가 통과했다. `ViewerCounter.java:50–65`의 엄격한 `>` 비교가 같거나 감소한 세션을 제외한다.
- 수동 확인: 첫 탭 닫기에서 API의 0명이 13.00초에 처음 관측됐다(`issue-107.md:155`). 집계 로그도 닫은 뒤 성공 집계 사이 7.75초 간격을 기록했다(`issue-107.md:174`). 두 번째 닫기에서는 Redis 6.00초, API 5.75초에 0명이 관측됐다(`issue-107.md:166`). 첫 회에 Redis 판을 직접 읽지 않았으므로 첫 회의 판 반영 시점을 API 표본으로 확정할 수 없다. 10초 안의 사용자 관측 조건은 첫 회에서 충족하지 못했다.

### AC 3 — 증가한 세션과 처음 보는 세션을 모두 셈

✅ 충족
- 테스트: `should count both a session that gains one byte and a first-seen session` (`ViewerCounterTest.java:194`)
- 구현: `ViewerCounter.aggregate()` (`ViewerCounter.java:50–65`)
- 근거: 같은 IP에서 기존 세션은 1바이트 늘고 새 세션은 0바이트로 시작한다. 쓰기에 사용한 결과가 2명이다.

### AC 4 — 두 집계 객체가 회차를 번갈아 맡아도 한 대와 매 회차 결과가 같음

✅ 충족
- 테스트: `should publish the same round counts when two counters alternate over the same history as one counter` (`ViewerCountIntegrationTest.java:436`, 회차 실행 `:208`)
- 구현: `ViewerCounter.aggregate()` (`ViewerCounter.java:47`), Redis 해시 읽기와 공개 (`ViewerSnapshot.java:58`, `:85`)
- 근거: 동일한 세 회차 입력으로 단일 객체와 교대 객체의 결과를 채널 조회 API에서 읽어 각각 `[2, 1, 0]`으로 단언한다. 두 객체의 `ViewerSnapshot`은 서로 다르고 실제 Redis를 공유한다.

### AC 5 — 이번 목록에서 사라진 세션은 `viewers:bytes`에서 제거됨

✅ 충족
- 테스트: `should replace session history with all current session ids and byte totals including uncounted sessions` (`ViewerCountIntegrationTest.java:450`)
- 구현: `ViewerCounter.java:48–58`, `ViewerSnapshot.java:37–45`, `:85–94`
- 근거: 기존 `gone` 필드가 빠지고 증가하지 않은 현재 세션과 다른 경로의 현재 세션이 정확히 남는다. 구현은 매 회차 새 임시 해시를 `RENAME`한다.

### AC 6 — 바이트 해시가 없으면 전부 처음 보는 세션으로 셈

✅ 충족
- 테스트: `should count all first-seen sessions even at zero bytes when session history is missing` (`ViewerCountIntegrationTest.java:467`, 해시 초기화 `:107–109`)
- 구현: `ViewerSnapshot.readSessionBytes()` (`ViewerSnapshot.java:58–62`), `ViewerCounter.java:54–56`
- 근거: 해시가 없는 실제 Redis에서 0바이트 두 세션을 집계해 채널 API 결과가 2명임을 확인한다.

### AC 7 — MediaMTX 실패 뒤 마지막 성공 회차 대비 증가분을 셈

✅ 충족
- 테스트: `should keep viewerCount of the previous snapshot when MediaMTX fails in the next round`, `should preserve session history when MediaMTX fails on a later page`, `should count only the session that gained bytes since the last successful round after MediaMTX recovers` (`ViewerCountIntegrationTest.java:421`, `:511`, `:528`)
- 구현: `MediaMtxClient.findHlsSessions()` (`MediaMtxClient.java:47–57`), `ViewerCounter.java:41–47`, `:65`
- 근거: 중간 실패 때 이전 수와 정확한 해시를 각각 확인한다. 복구 때 두 세션 중 하나만 1바이트 늘려 최종 1명을 단언하므로 기준 누락에 따른 2명과 비교 실패에 따른 0명을 모두 구별한다.

### AC 8 — 같은 IP의 증가 세션 6개와 비증가 3개 중 최대 5개를 셈

✅ 충족
- 테스트: 4개와 6개 증가 경계 (`ViewerCounterTest.java:220–228`), 정확히 5개 (`:276`), 경로별 5개 (`ViewerCountIntegrationTest.java:562`)
- 구현: `ViewerCounter.java:50–59`, `:72–81`
- 근거: 동일 IP의 비증가 3개를 입력 목록 앞에 두는 테스트가 아래·위 경계를 확인한다. 정확히 5개인 경계와 경로 분리도 확인한다. 구현은 바이트를 먼저 비교한 뒤 IP와 채널별로 한도를 적용한다.

### AC 9 — 집계가 Redis와 집계 로그에 시청자 IP를 남기지 않음

✅ 충족
- 테스트: `should leave no viewer IP in any Redis key or value after aggregating`, `should leave no viewer IP in the log after aggregating` (`ViewerCountIntegrationTest.java:578`, `:590`, Redis 값 검사 `:606–621`)
- 구현: `ViewerCounter.java:43–45`, `:48–66`, `:72–81`, `ViewerSnapshot.java:78–94`
- 근거: 알려진 두 IP를 넣어 Redis 키·해시 필드·값과 실제로 포착된 집계 로그에서 모두 부재를 단언한다. 저장 값은 세션 ID와 바이트 또는 방송 집계 수이며 실패 로그는 예외 클래스명만 쓴다. 이 판정은 이슈의 집계 동작과 PRD viewer V1의 집계 주소 처리 범위에 해당한다. 기존 nginx 요청 액세스 로그는 별도로 `$remote_addr` 형식을 사용한다(`infra/nginx/nginx.conf:7`, `:48`).

### AC 10 — 실제 방송 화면 새로고침 및 닫기 후 10초 내 반영

⚠️ 부분 충족
- 수동 확인: 새로고침이 1명에 안정된 첫 표본은 두 번의 화면에서 11.01초와 15.25초다. 두 번째에는 Redis 12.01초와 API 12.76초도 넘었다. 닫기 후 API가 0명인 첫 표본은 13.00초, 5.75초였다(`issue-107.md:150–170`). 두 번째의 250ms API·화면 표본과 1초 Redis 표본의 해상도로도 명확한 초과가 있다.
- 구현 경로: `ViewerCountScheduler.java:23`, `ViewerSnapshot.java:114–121`, `ChannelPage.tsx:24`. 화면은 5초 폴링을 사용한다(`broadcastView.ts:27–30`). 지연 원인은 확정되지 않았다.

### AC 11 — 실제 일시정지 및 재생 재개 후 10초 내 반영

⚠️ 부분 충족
- 테스트: `should stop loading when the video is paused`, `should restart loading when the video resumes after a pause` (`LivePlayer.test.tsx:63`, `:72`). 이벤트에 연결된 `stopLoad()`와 `startLoad()` 호출을 단언한다(`LivePlayer.tsx:68–82`).
- 수동 확인: 일시정지에서 MediaMTX 바이트가 208,970에서 멈추고 재개 후 첫 표본에서 213,806으로 늘었다. API는 일시정지 8.00초·8.27초, 재개 7.00초·9.02초로 두 번 모두 기준 안이다. 화면은 일시정지 10.01초(1초 표본으로 경계 판정 보류)·9.75초, 재개 11.01초·13.75초로 재개에서 명확히 초과했다(`issue-107.md:156–170`).

### 요약

AC 11개 중 — ✅ 8 / ⚠️ 3 / ❌ 0. AC 2·10·11의 10초 기준이 남았다.

### 갭이 있는 AC에 대한 추가 시나리오 제안

- [ ] [경계] 탭 닫기 — 마지막 바이트 증가가 직전 판 이후에 남아 있어도 로컬 두 API 환경에서 채널 API가 10초 이내 0명을 보여 준다.
- [ ] [경계] 새로고침 — 같은 시청자의 두 세션이 관측되어도 Redis 판·채널 API·화면이 10초 이내 안정적으로 1명으로 돌아온다.
- [ ] [경계] 일시정지와 재개 — 실제 재생 로딩 상태가 바뀔 때 화면이 각 동작으로부터 10초 이내 0명과 1명을 보여 준다.

### 가짜 테스트 목록

발견 없음. 관련 백엔드 테스트의 Green XML을 읽었으며 테스트와 실측을 이 단계에서 별도로 재실행하지 않았다. 변이 검사는 요청 범위에 없었다.

### 실행한 명령 목록

1. `Get-Content C:/tdd-harness/agents/ac-verifier.md` → 검증·기록 절차 확인.
2. `Get-Content .claude/harness.json`, `gh issue view 107` → 시나리오 경로와 GitHub AC 11개 확인.
3. `rg -n -A 54` 등으로 PRD V1·확정 사양 7절·시나리오 AC 대조표를 읽음 → 수동 포함 AC 2·10·11과 두 실측 표 확인.
4. 구현·테스트 일괄 `rg` 명령을 PowerShell에서 실행 → Bash 경로 확장이 구문 오류여서 개별 경로로 재실행.
5. `rg -n` 및 `Get-Content`로 `ViewerCounter`, `ViewerSnapshot`, `MediaMtxClient`, `ViewerCountScheduler`, `LivePlayer`, 관련 테스트를 확인 → AC별 실제 입력·호출·단언과 구현 흐름 확인.
6. `git rev-parse --short HEAD`, `Get-ChildItem backend/build/test-results/test -Filter TEST-*.xml -Recurse` 및 대상 XML 읽기 → `2578bd3`, 집계 단위 19개·통합 25개·MediaMTX 13개에서 실패와 오류 0.
7. `rg`로 `ViewerCountIntegrationTest` 준비·회차·복구, nginx 액세스 로그·캐시, `broadcastView` 폴링을 확인 → 해시 부재와 각 관측 범위를 확인.

## 10초 반영 지연 조사

- **로컬 시계 역행.** 실행 중인 스택에서 Redis `TIME`, `PTTL viewers:lock`(잠금의 남은 시간, ms), `GET viewers:current`를 읽기 전용으로 250ms 간격에 관측했다. 같은 판이 유지되는 동안 Redis 시계가 연속 두 표본에서 뒤로 갔고, 잠금의 남은 시간이 2,286 → 2,887 → 4,083ms로 늘었다. 두 번째 관측에서도 2,334 → 2,891 → 4,106ms로 늘었다. Windows Stopwatch(단조 시계)로 잰 성공 판 사이 간격은 평소 4.44~4.69초였고, 첫 역행이 포함된 구간은 9.216초였다. 두 API 인스턴스는 HTTP 200으로 응답했고, 성공한 집계의 처리 시간은 10~25ms였다.
- **3초 바이트 관측.** 같은 스택에서 코드와 환경을 유지하고 데모 채널 62를 단일 Chromium 세션으로 재생했다. 11:50:59~11:52:11 KST에 3초 간격 24구간 모두 `outboundBytes`가 증가했다. 구간당 87,008~160,398바이트, 누적 30,696 → 2,791,742바이트였다. 단일 데모 송출에서 확인한 결과다.
- **현행 주기의 지연.** 시계가 안정돼도 종료나 일시정지 직후 첫 집계에서 바이트가 증가하면 다음 집계까지 기다린다. 5초 집계 두 회차에 기존 화면의 5초 폴링과 nginx 캐시 지연이 더해지면 10초를 넘길 수 있다.
- **보완 후보는 보류 중.** 3초 집계와 더 짧은 잠금에서 만료된 작업의 쓰기를 막는 방법을 검토한다. 평소 5초 화면 폴링을 유지하고 동작이 발생한 탭만 한 번 더 조회하는 안을 검토하며, 시계 역행은 별도 로컬 환경 문제로 다룬다.

### 보완 결정

독립 검증의 AC 2·10·11과 지연 조사에 따라 3초 집계, 2초 잠금과 쓰기 직전 소유권 확인, 방송 중 기존 5초 폴링에 진입·재생 상태 전환 후 해당 탭의 1회 추가 조회를 적용한다. 기존 AC 검증은 첫 구현의 판정으로 보존한다.

### 보완 Red

- 실제 Redis에서 첫 작업의 MediaMTX 응답을 래치로 막고, 잠금 키 만료와 두 번째 판 공개를 관측한 다음 첫 작업을 재개했다. 각 순서를 JVM 단조 시각으로 단언했다. 첫 재현에서 PTTL 표본은 3,903ms, 첫 요청 진입부터 실제 만료 관측까지는 3,697ms였다. 새 판 1의 2명과 `{new-a=10, new-b=20}`이 만료 작업의 판 2, 1명, `{stale=1}`로 바뀌었다. 전체 Red에서도 판 16이 17로 덮였으며 덮어쓰기 건수는 1/1이었다.
- 전체 백엔드 836개 중 보완 실패는 3개였다. 집계 설정은 3,000ms 기대에 5,000ms, Redis 잠금은 2,000ms 이하 기대에 3,983ms, 만료 작업은 최신 판 보존 기대에 덮어쓰기 1개였다. nginx 캐시 시험 2개(`NginxBroadcastListCacheTest.java:132`, `NginxChannelCacheTest.java:209`)도 기존 코드에서 실패했다.
- 전체 프런트엔드 278개 중 보완 3개가 실패했다. 최초 진입과 재생 상태 변경 시 10초가 되기 전에 새 숫자가 표시되지 않았다. 언마운트 시나리오는 먼저 확인한 추가 조회가 3회 기대에 2회였다. 기존 275개는 통과했다.
- 잠금 관련 기존 시험은 승인된 2초 상한을 단언하게 수정했다. `check-scenarios`의 원래 및 보완 시나리오 22개와 추가·수정 테스트 이름 22개가 일치했다.

### 보완 Green

- `ViewerCountScheduler.run()`을 3초마다 실행한다. `ViewerSnapshot.tryLock(String ownerToken)`은 2초 동안 소유자 토큰을 보관한다. `write(String ownerToken, List<LiveBroadcast> live, Map<Long, Long> countsByBroadcastId, Map<String, Long> sessionBytes)`는 Redis 토큰을 확인하면서 판과 바이트를 함께 공개하고 공개 여부를 반환한다.
- Redis 재현에서 래치 순서와 시각 확인이 끝난 뒤 덮어쓰기는 **1/1 → 0/1**이었다. 대상 Green의 초기 TTL 표본은 1,992ms, 첫 작업 진입부터 실제 만료 관측까지는 1,856ms였다. 전체 Green에서는 각각 1,995ms와 1,874ms였고 새 판 16(2명과 새 세션 두 개의 해시)이 유지됐다.
- `PlayerArea`와 `HlsPlayer`에 `onPlaybackChange?: () => void`를 추가했다. 채널 화면은 5초 일반 조회를 유지한다. 진입, 일시정지, 재생에서 마지막으로 잡힌 9초 예약만 남고 첫 자동 재생과 페이지 이탈로 추가 호출이 중복되지 않는다.
- 전체 백엔드 836개와 프런트엔드 36개 파일·278개 테스트가 모두 통과했다. Red에서 실패한 nginx 캐시 테스트도 이 전체 Green 실행에서는 통과했다. 시나리오 22개와 테스트 이름 22개가 일치한다. Green에서 테스트 파일을 바꾸지 않았다.
- 보완 코드의 실제 방송 반영 시간은 마지막 수동 확인에서 별도로 기록한다.

## 보완 후 수동 재검증

2026-12-03 KST에 커밋 `0ef855a`를 확인했다. 기존 Docker 스택에서 `api-1`, `api-2`, `nginx`를 워크트리 코드로 재빌드하고 데모 채널 62를 Chromium 단일 세션에서 재생했다. 각 동작은 새 Redis 판을 관측한 직후 수행했다. API와 화면은 250ms, Redis `TIME`·판·MediaMTX 바이트는 1초 간격으로 관측했다.

### 첫 번째 확인

| 동작과 목표 | 동작 시각 | Redis 판 반영(경과) | 채널 API 반영(경과) | 화면 반영(경과) |
| --- | --- | --- | --- | --- |
| 새로고침 후 1명 | 12:15:07.615 | 12:15:13.624 (6.01초) | 12:15:14.368 (6.75초) | 12:15:16.868 (9.25초) |
| 탭 닫은 뒤 0명 | 12:15:24.192 | 12:15:30.205 (6.01초) | 12:15:31.202 (7.01초) | — |
| 일시정지 후 0명 | 12:15:46.268 | 12:15:52.282 (6.01초) | 12:15:52.028 (5.76초) | 12:15:55.524 (9.26초) |
| 다시 재생 후 1명 | 12:16:02.837 | 12:16:05.839 (3.00초) | 12:16:06.601 (3.76초) | 12:16:10.589 (7.75초) |

- 첫 회차의 모든 관측값은 10초 이내였다. 일시정지 때 Redis 판과 API의 관측 순서는 두 표본 간격의 차이 안에 있다.
- 일시정지 시 217,973바이트에서 첫 1초 표본의 222,067바이트까지 증가한 뒤 고정됐다. 재개 후 첫 0.02초 표본은 232,655바이트, 1.01초 표본은 284,068바이트였다.
- 새로고침 뒤 8.01초에 Redis 벽시계가 1.155초, 재개 뒤 약 8초에 1.330초 역행했다. 반영은 두 경우 모두 10초 이내였고 로컬 Redis 시계 역행은 계속 관측됐다.

### 두 번째 확인

| 동작과 목표 | 동작 시각 | Redis 판 반영(경과) | 채널 API 반영(경과) | 화면 반영(경과) |
| --- | --- | --- | --- | --- |
| 새로고침 후 1명 | 12:16:41.757 | 12:16:47.761 (6.00초) | 12:16:48.765 (7.01초) | 12:16:51.008 (9.25초) |
| 탭 닫은 뒤 0명 | 12:16:58.317 | 12:17:04.322 (6.00초) | 12:17:05.317 (7.00초) | — |
| 일시정지 후 0명 | 12:17:20.419 | 12:17:26.426 (6.01초) | 12:17:25.926 (5.51초) | 12:17:29.682 (9.26초) |
| 다시 재생 후 1명 | 12:17:36.972 | 12:17:39.971 (3.00초) | 12:17:40.978 (4.01초) | 12:17:44.724 (7.75초) |

- 일시정지 직전 218,563바이트에서 1.01초 뒤 222,657바이트까지 늘고 고정됐다. 재생 후 0.02초 표본은 233,253바이트, 1초 표본은 277,607바이트였다.
- 탭 닫기 8초 뒤 Redis 시계가 1.252초, 일시정지 14초 뒤 0.987초 역행했다. 두 역행 모두 해당 동작이 반영된 뒤 관측됐다.
- 두 회차에서 새로고침·닫기·일시정지·재생이 모두 10초 이내에 반영됐다. 화면의 가장 늦은 반영은 일시정지 후 9.26초였고, 탭 닫기의 가장 늦은 API 반영은 7.01초였다.

---

## AC 재검증

> `harness:ac-verifier` 재검증 원문 (2026-12-03 KST, `0ef855a`).

### AC 2 — 나간 세션은 바이트가 늘지 않은 첫 집계에서 10초 안에 빠짐

✅ 충족. 바이트 증감 경계 비교와 0명 단언은 기존 단위 테스트로 유지된다(`ViewerCounterTest.java:194–216`). 보완 수동 확인에서 탭을 닫은 뒤 Redis 판은 각각 6.01초와 6.00초, 채널 API는 7.01초와 7.00초에 0명으로 반영됐다(`issue-107.md:365`, `:378`). 두 번 모두 Redis 판이 방금 바뀐 직후 탭을 닫았다.

### AC 4 — 두 집계 객체가 회차를 번갈아 맡아도 한 대와 결과가 같음

✅ 충족. 기존 교대 회차 테스트의 두 객체가 각각 같은 Redis를 이용하며 두 경로 모두 `[2, 1, 0]`을 단언한다. 보완 테스트에는 첫 작업의 시작, Redis 잠금 실만료, 후속 판 공개, 첫 작업 재개가 이 순서였음을 래치와 단조 시각으로 확인하는 단언이 있다(`ViewerCountIntegrationTest.java:558–606`). 실제 Redis 백엔드에서 실행하는 Lua가 토큰 확인 뒤에만 기준 바이트와 포인터를 같은 호출에서 바꾼다(`ViewerSnapshot.java:37–48`, `:98`). 보호가 없던 Red는 1/1 덮어썼고, Green은 0/1이었다(`issue-107.md:343`, `:351`). 최신 전체 Green XML에서 최신 판 16, 2명과 최종 판 16, 2명, 덮어쓰기 0을 확인했다. 테스트 자체는 판 번호, 방송 수, 바이트 해시 전체의 동일성을 단언한다. 재검증 단계에서 별도 변이는 실행하지 않았다.

### AC 10 — 실제 방송 화면 새로고침 및 닫기 후 10초 내 반영

✅ 충족. 새로고침 후 Redis 판은 6.01초와 6.00초, API는 6.75초와 7.01초, 화면은 두 번 모두 9.25초에 안정적으로 1명에 도달했다. 닫기는 두 회차 모두 채널 API 7.01초 이내에 0명으로 반영됐다(`issue-107.md:364–365`, `:377–378`). 화면 진입 후 정확히 9초에 한 번 재조회하고, 첫 자동 재생 때문에 조회가 더 추가되지 않는 테스트가 있다(`ChannelPage.test.tsx:128–149`, `ChannelPage.tsx:16`, `:30–39`). 페이지 이탈 시 타이머 취소도 별도로 검증한다(`ChannelPage.test.tsx:184–200`).

### AC 11 — 실제 일시정지 및 재생 재개 후 10초 내 반영

✅ 충족. 일시정지 후 0명은 채널 API 5.76초와 5.51초, 화면은 두 회차 모두 9.26초에 관측됐다. 재개 후 1명은 채널 API 3.76초와 4.01초, 화면은 두 회차 모두 7.75초에 관측됐다. 실제 MediaMTX 누적 바이트는 일시정지 후 수신 중이던 분량이 반영된 다음 멈췄고, 재개 후 다시 증가했다(`issue-107.md:366–371`, `:379–382`). 플레이어 이벤트는 마지막 동작의 일회성 조회를 예약하고 연속 전환 시 이전 예약을 취소한다(`LivePlayer.tsx:127–136`, `ChannelPage.tsx:30–39`). 테스트는 연속 동작 이후 조회 시간과 화면에 표시된 시청자 수의 감소와 증가를 단언한다(`ChannelPage.test.tsx:152–181`).

### 기존 충족 판정 승계

| AC | 판정 | 보완 diff 및 회귀 근거 |
| --- | --- | --- |
| 1 | ✅ | 신규 세션과 바이트가 같은 세션에서 1명을 쓰는 비교·저장 입력 경로와 단언을 유지했다. |
| 3 | ✅ | +1바이트 기존 세션과 0바이트 신규 세션을 함께 세는 경로와 단언을 유지했다. |
| 5 | ✅ | Lua 소유권 확인 뒤 같은 임시 해시 `RENAME`을 수행하며 전체 해시 교체 회귀 테스트가 통과했다. |
| 6 | ✅ | `readSessionBytes()`의 빈 해시 처리와 0바이트 새 세션 집계 경로를 유지했다. |
| 7 | ✅ | MediaMTX 실패 시 바이트·판 쓰기 전에 종료한다. 부분 페이지 실패와 복구 회귀 테스트가 통과했다. |
| 8 | ✅ | 증가 여부를 먼저 판단하고 같은 채널과 IP에 한도를 적용하는 순서와 4·5·6개 경계 단언을 유지했다. |
| 9 | ✅ | 추가 잠금 값은 임의 소유자 토큰이며 주소를 포함하지 않는다. 기존 Redis·집계 로그 IP 부재 테스트가 통과했다. 집계 범위는 이전 판정과 같다. |

### 요약

AC 11개 중 ✅ 11 / ⚠️ 0 / ❌ 0. 10초 시간 기준은 기록된 두 로컬 Docker 회차에서 충족했다. API와 화면은 250ms, 판과 MediaMTX는 1초 단위로 관측했으므로 표본 간격 안에서 관측 순서는 바뀔 수 있다. 로컬 Redis 시계 역행은 보완 후에도 관측됐다. 이번 결과는 로컬 단일 데모 송출과 문서의 동작 배치에 대한 판정이다. 관측된 역행 일부는 해당 동작 반영 뒤였다. 가짜 테스트는 발견되지 않았다.

### 실행한 명령 목록

1. `git status --short --branch`, `git log -6 --oneline`, `git diff --stat 2578bd3..HEAD`, 시나리오 문서 `rg` 및 `Get-Content` → `0ef855a`와 보완 수동 두 회차, 기존 원문을 확인했다.
2. `git diff 2578bd3..HEAD`의 운영 코드 5개 파일, 관련 테스트 `rg` → 3초·2초·소유권 확인과 5초 일반 폴링·9초 일회 조회 경로를 확인했다.
3. `Get-ChildItem backend/build/test-results/test -Filter TEST-*.xml` 후 XML 합계, 대상 XML의 `rg` → 최신 백엔드 836개에서 실패와 오류 0, 실제 Redis 오래된 판 덮어쓰기 0을 확인했다.
4. `Get-Content`로 보완 테스트 본문과 `rg`로 PRD V1 및 로직 줄 번호를 확인했다. 프런트엔드 전체 결과와 수동 시각은 승인된 보완 기록을 사용했다.

---

## 코드 리뷰

> `harness:code-reviewer` 출력 원문 (2026-12-03). 구현자는 고치지 않는다. 이견은 아래 `### 구현자 이견`에만 쓴다.

### 🔴 1 — 잠금이 만료된 집계의 순위 판이 방송 목록 조회에 나온다

- 위치: `backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java:82`, `:98`, `:107`, `backend/src/main/java/com/livestream/broadcast/BroadcastListService.java:35`.
- 상황: 첫 집계를 MediaMTX 조회에서 멈춘다. 잠금이 만료된 뒤 둘째 집계가 2명인 판을 공개한다. 첫 집계가 이어서 1명인 판을 준비하지만 소유권 확인에 실패한다. 이후 방송 목록에서 그 실패한 판 번호를 지정하면 현재 공개 판으로 대체해야 하는데 실패한 판과 1명이 반환된다.
- 근거: `write`의 `ZADD`는 토큰을 확인하는 Lua 호출 전에 최종 이름의 순위 키를 만들고, 토큰 불일치 분기는 그 키를 그대로 둔다. `isAlive`는 이 순위 키의 존재로 판단하며, `list`는 지정된 판이 살아 있으면 `viewers:current`와 무관하게 그 판에서 응답한다. 토큰 검사는 최신 판 포인터와 바이트 해시를 보호하지만, 목록에서 번호로 지정할 수 있는 순위 판의 공개를 막지 못한다. 이는 viewer V1의 만료 작업 공개 금지와 어긋난다.
- 제안 시나리오: - [ ] [예외] `BroadcastListIntegration` — should fall back to the current snapshot when a paused round expires, a second round publishes, and the rejected snapshot is requested after the paused round resumes

### ⚪ 1 — 시나리오 문서 앞부분의 시그니처와 위험 표가 보완 결정과 다르다

- `docs/result/scenarios/issue-107.md:33`의 `write` 시그니처에 보완 후 토큰과 반환 타입이 없고, `:191`은 4초 만료 이후 처리를 범위 밖이라고 적고 있다. 문서 하단의 2초·토큰 보완 결정과 최신 코드가 일치한다. 앞부분을 최초 승인 기록으로 명시하거나 보완 결정에 맞춰 갱신하면 두 시점을 구분하기 쉽다.

### 요약

🔴 1 / 🟡 0 / ⚪ 1. Lua에서 토큰 확인과 기준 바이트·현재 판 포인터 갱신은 한 명령으로 묶여 있다. MediaMTX 조회 실패는 바이트 및 판 쓰기 전에 반환된다. hls.js 로딩 제어는 영상 이벤트에 연결되고, 소스 변경 시 리스너를 제거한다. 채널의 단발 조회 예약은 채널 변경, 재생 전환, 언마운트에서 이전 예약을 해제한다.

### 판단하지 않은 것

- 수용 기준별 재판정과 브라우저 실측은 독립 AC 검증 기록의 범위다.
- 로그 개인정보 보안 스캔, 비밀값, 의존성 취약점은 보안 점검의 범위다. 이번 리뷰는 세션 주소가 집계 계산에 쓰이며 바이트 해시 및 집계 로그 인자에 전달되지 않는 코드 경로를 읽었다.
- 기존 네이티브 HLS 재생과 로컬 Redis 시계 역행은 보완 설계에서 분리한 범위다.

### 실행한 명령 목록

1. `Get-Content C:/tdd-harness/agents/code-reviewer.md`로 코드 리뷰 절차를 확인했다.
2. `Get-Content .claude/harness.json`과 `rg -n '^## |^### '`로 운영 코드 범위와 문서 절을 찾았다. `git status --short --branch`, `git rev-parse --short HEAD`, `git diff --stat 77c0a9b...HEAD`로 현재 커밋과 변경을 확인했다. 같은 기준의 `git diff --no-ext-diff`로 운영 코드 변경을 읽었다.
3. `Get-Content`와 `rg`로 시나리오 시그니처·위험·보완 절, PRD V1·V2, `CLAUDE.md`의 계층 규칙, 이슈 #107을 확인했다. 운영 코드 참조 경로를 검색하고 `git diff --check`를 실행했다.
4. `Get-Content`와 `rg -n`으로 `ViewerSnapshot`, `BroadcastListService`, `BroadcastListController`, `MediaMtxClient`, `ChannelPage`, `LivePlayer`, 사용 중인 hls.js의 영상 분리 경로를 확인했다. 판 준비 및 소비 경로를 대조해 위 결함을 확인했다.

### 결함 처리

- 🔴 1 — 실제 Redis에서 첫 작업을 래치로 중단하고 잠금 만료와 후속 판 공개를 확인한 뒤 재개했다. 신규 테스트 한 개에서 수정 전에는 거부된 판 2와 1명이 조회됐다(노출 1/1). 수정 후에는 같은 요청으로 현재 판 1과 2명이 조회됐다(노출 0/1). 순위 집합을 2분 만료 임시 키에 쓰고, Redis에서 잠금 소유권을 확인한 뒤 공개 키로 옮긴다.

## 리팩터링 점검

운영 변경 파일 6개(`MediaMtxClient`, `ViewerCountScheduler`, `ViewerCounter`, `ViewerSnapshot`, `ChannelPage`, `LivePlayer`)의 중복, 이름, 책임, 복잡도와 컨벤션을 검토했다. 변경을 정당화할 항목과 코드 리뷰의 구조 개선 권장 항목이 없었다. 마지막 전체 테스트는 순위 공개 수정 전 Green에서 실행했다. 순위 공개 수정은 신규 통합 테스트 한 개에서 재검증했다.

## 보안 점검

| 분류 | 판정 |
| --- | --- |
| 🔴 즉시 수정 | 0건 |
| 🟡 권장 수정 | 0건 |
| ⚪ 무시 가능 | 0건 |

- JDK 21의 `gradlew.bat compileJava compileTestJava`와 Node 24의 `tsc -b`를 통과했다. 설정된 `npm audit`에서 취약점 0건이 확인됐다. Gradle 의존성의 별도 감사 명령은 구성돼 있지 않으며, 이 변경은 의존성 선언과 잠금 파일을 수정하지 않았다.
- 변경된 운영 코드의 자격증명 리터럴, 알려진 비밀 키 접두사와 브라우저 공개 환경변수 접두사를 검색했다. 해당 항목이 없었다. `.env`는 Git에서 무시되며 브랜치 변경 경로와 작업 트리에 추적되는 환경 파일이 없다.
- `ViewerCounter`에서 주소는 IP별 한도를 적용하는 메모리 맵에 사용한다. `ViewerSnapshot`의 바이트 해시는 세션 ID와 바이트 수를 보관한다. 로그는 건수·경과 시간·MediaMTX 예외 클래스 이름을 기록한다. 잠금 소유자 토큰은 Redis에 2초 동안 보관하고 로그에 넣지 않는다. 채널의 추가 조회는 기존 공개 API를 사용한다.
