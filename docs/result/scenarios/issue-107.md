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
    Map<String, Long> readSessionBytes();
    void write(List<LiveBroadcast> live, Map<Long, Long> countsByBroadcastId,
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

결과는 구현 후 기록한다.

## 놓치기 쉬운 위험

| 위험 | 처리 | 근거 |
| --- | --- | --- |
| 후속 페이지에서 조회가 실패했을 때 앞 페이지 결과만 다음 회차의 기준이 됨 | 시나리오 | [예외] `ViewerCountIntegration` — should preserve session history when MediaMTX fails on a later page |
| 두 서버가 동시에 집계를 시작함 | 이미 막힘 | [경계] `ViewerCountIntegration` — should not read the session list again when a second counter runs before the lock expires. `backend/src/main/java/com/livestream/broadcast/ViewerSnapshot.java:40`의 기존 잠금과 `backend/src/main/java/com/livestream/broadcast/ViewerCounter.java:36`의 조기 반환을 검증한다. 4초가 지난 뒤에도 완료되지 않은 회차의 잠금 방식 변경은 이번 이슈 범위 밖이다. |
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
